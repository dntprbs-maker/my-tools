package kr.woos.minutes

import java.io.*
import java.net.*
import java.security.MessageDigest
import java.util.UUID
import org.json.*

internal fun InputStream.digest(algorithm:String):String=use {
    val md=MessageDigest.getInstance(algorithm)
    val buf=ByteArray(65536)
    while(true){
        val n=read(buf)
        if(n<0) break
        md.update(buf,0,n)
    }
    md.digest().joinToString(""){"%02x".format(it)}
}

internal interface Remote {
    fun page(cursor:String?,visit:(String,String,String)->Unit):String
    fun put(file:File):String
    fun get(id:String,out:OutputStream)
}

internal class Drive(private val token:String):Remote {
    private fun connect(path:String):HttpURLConnection {
        val con=URL("https://www.googleapis.com/"+path).openConnection() as HttpURLConnection
        con.connectTimeout=20000
        con.readTimeout=90000
        con.instanceFollowRedirects=false
        con.setRequestProperty("Authorization","Bearer $token")
        return con
    }
    private fun HttpURLConnection.response():InputStream {
        if(responseCode !in 200..299) throw IOException("HTTP $responseCode")
        return inputStream
    }
    private fun json(path:String):JSONObject {
        val c=connect("drive/v3/"+path)
        try{return JSONObject(c.response().bufferedReader().use{it.readText()})}
        finally{c.disconnect()}
    }
    fun owner()=json("about?fields=user(permissionId)").getJSONObject("user").getString("permissionId")
    override fun get(id:String,out:OutputStream) {
        require(id.matches(Regex("[A-Za-z0-9_-]+")))
        val c=connect("drive/v3/files/$id?alt=media")
        try{c.response().use{it.copyTo(out)}}finally{c.disconnect()}
    }
    override fun put(file:File):String {
        val name=file.name
        val meta=JSONObject().put("name",name).put("parents",JSONArray().put("appDataFolder"))
        val mime=if(name.endsWith(".m4a")) "audio/mp4" else "application/json"
        val boundary=UUID.randomUUID().toString()
        val head="--$boundary\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n$meta\r\n--$boundary\r\nContent-Type: $mime\r\n\r\n".toByteArray()
        val tail="\r\n--$boundary--\r\n".toByteArray()
        val c=connect("upload/drive/v3/files?uploadType=multipart&fields=id,md5Checksum")
        try {
            c.doOutput=true
            c.requestMethod="POST"
            c.setRequestProperty("Content-Type","multipart/related; boundary=$boundary")
            c.setFixedLengthStreamingMode(file.length()+head.size+tail.size)
            c.outputStream.buffered().use{out->
                out.write(head)
                file.inputStream().use{it.copyTo(out)}
                out.write(tail)
            }
            val result=JSONObject(c.response().bufferedReader().use{it.readText()})
            check(file.inputStream().digest("MD5")==result.getString("md5Checksum"))
            return result.getString("id")
        } finally{c.disconnect()}
    }
    override fun page(cursor:String?,visit:(String,String,String)->Unit):String {
        val initial=cursor?:json("changes/startPageToken").getString("startPageToken")
        var page=cursor
        val fields="id,name,md5Checksum,trashed"
        do {
            val next=page?.let{"&pageToken="+URLEncoder.encode(it,"UTF-8")}.orEmpty()
            val list=if(cursor==null) json("files?spaces=appDataFolder&q=trashed%3Dfalse&fields=nextPageToken,files($fields)$next")
                else json("changes?spaces=appDataFolder&fields=nextPageToken,newStartPageToken,changes(file($fields))$next")
            val items=list.getJSONArray(if(cursor==null)"files" else "changes")
            for(i in 0 until items.length()){
                val obj=items.getJSONObject(i)
                val f=if(cursor==null)obj else obj.optJSONObject("file")?:continue
                if(!f.optBoolean("trashed"))visit(f.getString("name"),f.getString("id"),f.optString("md5Checksum"))
            }
            page=list.optString("nextPageToken").takeIf{it.isNotEmpty()}
            if(page==null)return if(cursor==null)initial else list.getString("newStartPageToken")
        }while(true)
    }
}

internal fun syncFiles(dir:File,remote:Remote,checkActive:()->Unit={}) {
    val journal=Journal(dir)
    val cursor=File(dir,"cursor")
    val token=remote.page(if(cursor.exists())cursor.readText() else null){name,id,hash->
        checkActive()
        if(Journal.pattern.matches(name) && !journal.known(name)){
            val bytes=ByteArrayOutputStream()
            remote.get(id,bytes)
            check(bytes.toByteArray().inputStream().digest("MD5")==hash)
            journal.receive(name,bytes.toString("UTF-8"))
        }else if(name.matches(Regex("[0-9]{13,16}[.]m4a")) && hash.isNotBlank()){
            File(dir,"$name.remote").safeWrite("$id $hash")
        }
    }
    checkActive()
    cursor.safeWrite(token)
    for(f in journal.pending()){
        checkActive()
        remote.put(f)
        journal.sent(f)
    }
    for(job in dir.listFiles().orEmpty().filter{it.name.matches(Regex("[0-9]{13,16}[.]audiojob"))}){
        checkActive()
        val f=File(dir,job.nameWithoutExtension+".m4a")
        val ref=File(dir,f.name+".remote")
        when(job.readText()){
            "up"->{
                val hash=f.inputStream().digest("MD5")
                if(!ref.exists() || !ref.readText().endsWith(" $hash"))
                    ref.safeWrite(remote.put(f)+" "+hash)
            }
            "down"->if(!f.exists()){
                val (id,hash)=ref.readText().split(" ")
                val temp=File(dir,f.name+".download")
                temp.outputStream().use{remote.get(id,it)}
                check(temp.inputStream().digest("MD5")==hash)
                check(!f.exists()&&temp.renameTo(f))
            }
            else->continue
        }
        job.safeWrite("done")
    }
}
