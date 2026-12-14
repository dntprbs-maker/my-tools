package kr.woos.minutes

import org.json.*
import java.io.File
import java.util.UUID

internal fun File.safeWrite(body:String) {
    val temp=File(parentFile,name+"."+UUID.randomUUID()+".tmp")
    temp.outputStream().use{it.write(body.toByteArray());it.fd.sync()}
    java.nio.file.Files.move(temp.toPath(),toPath(),java.nio.file.StandardCopyOption.REPLACE_EXISTING,java.nio.file.StandardCopyOption.ATOMIC_MOVE)
}

// Each change is immutable. Acknowledgements are local, so retries cannot
// roll back a newer edit. Equal logical clocks use a stable UUID tie break.
internal class Journal(val dir:File) {
    companion object {
        val pattern=Regex("""([0-9]{13,16})-([0-9]{16})-([a-f0-9-]{36})[.](evt|sum)""")
        private val guard=Any()
    }
    private val log=File(dir,"changes").apply{mkdirs()}
    fun events()=log.listFiles().orEmpty().filter{pattern.matches(it.name)}
    fun pending()=events().filterNot{File(log,it.name+".sent").exists()}
    fun sent(f:File)=File(log,f.name+".sent").safeWrite("ok")
    fun known(name:String)=pattern.matches(name)&&File(log,name).exists()
    private fun changes(id:Long)=events().filter{it.name.startsWith("$id-")}.sortedBy{it.name}
    fun add(id:Long,key:String,value:Any)=synchronized(guard){
        require(id>1)
        val last=changes(id).lastOrNull()?.name?.split("-")?.get(1)?.toLong()?:0
        val version=maxOf(System.currentTimeMillis(),last+1).toString().padStart(16,'0')
        val ext=if(key=="summary")"sum" else "evt"
        val f=File(log,"$id-$version-${UUID.randomUUID()}.$ext")
        require(pattern.matches(f.name))
        f.safeWrite(JSONObject().put("key",key).put("value",value).toString())
        rebuild(id)
    }
    fun receive(name:String,body:String)=synchronized(guard) {
        val id=pattern.matchEntire(name)!!.groupValues[1].toLong()
        val f=File(log,name)
        if(!f.exists()){
            val data=JSONObject(body)
            require(data.getString("key").matches(Regex("base|summary|[nt][0-9]+")))
            f.safeWrite(body)
        }
        rebuild(id)
        sent(f)
    }
    fun rebuild(id:Long)=synchronized(guard){
        val values=mutableMapOf<String,Any>()
        for(f in changes(id)){
            val obj=JSONObject(f.readText())
            values[obj.getString("key")]=obj.get("value")
        }
        val base=values["base"] as? JSONObject?:return@synchronized
        values["summary"]?.let{File(dir,"$id.brief").safeWrite(it.toString())}
        val rows=base.getJSONArray("rows")
        val names=base.optJSONObject("names")?:JSONObject()
        for((k,v) in values) when(k.first()){
            't'->rows.optJSONObject(k.drop(1).toInt())?.let{row->
                if(!row.has("original"))row.put("original",row.getString("text"))
                row.put("text",v)
            }
            'n'->names.put(k.drop(1),v)
        }
        File(dir,"$id.names").safeWrite(names.toString())
        File(dir,"$id.json").safeWrite(rows.toString())
    }
    fun create(id:Long,rows:JSONArray,names:JSONObject=JSONObject()){
        add(id,"base",JSONObject().put("rows",rows).put("names",names))
    }
    fun names(id:Long)=File(dir,"$id.names").let{if(it.exists()) JSONObject(it.readText()) else JSONObject()}
}
