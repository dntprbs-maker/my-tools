package kr.woos.minutes

import java.io.*
import org.junit.*
import org.junit.Assert.*
import org.junit.rules.TemporaryFolder
import org.json.*

class SyncTest {
    @get:Rule val folder=TemporaryFolder()
    private val id=1800000000000L
    private val rows get()=JSONArray().put(JSONObject().put("id",1).put("sec",0).put("text","안녕하세요"))
    private val a by lazy{folder.newFolder("phoneA")}
    private val b by lazy{folder.newFolder("phoneB")}
    private val cloud=Memory()
    private class Memory:Remote {
        val entries=mutableListOf<Pair<String,ByteArray>>()
        var reads=0
        var broken=false
        override fun put(file:File):String{
            if(broken) throw IOException()
            entries.add(file.name to file.readBytes())
            return entries.lastIndex.toString()
        }
        override fun get(id:String,out:OutputStream){
            reads++
            out.write(entries[id.toInt()].second)
        }
        override fun page(cursor:String?,visit:(String,String,String)->Unit):String{
            for(i in (cursor?.toInt()?:0) until entries.size) {
                val (name,data)=entries[i]
                visit(name,i.toString(),data.inputStream().digest("MD5"))
            }
            return entries.size.toString()
        }
    }
    @Test fun safeSelection(){
        assertEquals(listOf(2,3),selected("[2][3][3][9] 잘못된 문장",3))
        assertTrue(runCatching{selected("[0][5]",3)}.isFailure)
    }
    @Test fun originalAndSummary(){
        val j=Journal(a)
        j.create(id,rows)
        j.add(id,"t0","수정문")
        j.add(id,"summary","요약문")
        syncFiles(a,cloud);syncFiles(b,cloud)
        val row=JSONArray(File(b,"$id.json").readText()).getJSONObject(0)
        assertEquals("안녕하세요",row.getString("original"))
        assertEquals("수정문",row.getString("text"))
        assertEquals("요약문",File(b,"$id.brief").readText())
    }
    @Test fun restoreAndMerge(){
        Journal(a).create(id,rows)
        syncFiles(a,cloud);syncFiles(b,cloud)
        assertEquals(File(a,"$id.json").readText(),File(b,"$id.json").readText())
        Journal(a).add(id,"n1","김실장")
        Journal(b).add(id,"t0","월요일 확정")
        syncFiles(a,cloud);syncFiles(b,cloud);syncFiles(a,cloud)
        for(dir in listOf(a,b)){
            assertEquals("김실장",Journal(dir).names(id).getString("1"))
            assertTrue(File(dir,"$id.json").readText().contains("월요일 확정"))
        }
        val count=cloud.reads
        syncFiles(b,cloud)
        assertEquals(count,cloud.reads)
    }
    @Test fun offlineRetryAndIsolation(){
        Journal(a).create(id,rows)
        cloud.broken=true
        assertTrue(runCatching{syncFiles(a,cloud)}.isFailure)
        assertEquals(1,Journal(a).pending().size)
        cloud.broken=false
        syncFiles(a,cloud);syncFiles(a,cloud)
        assertEquals(1,cloud.entries.size)
        syncFiles(b,Memory())
        assertFalse(File(b,"$id.json").exists())
    }
    @Test fun audioOptIn(){
        File(a,"$id.m4a").writeText("audio")
        Journal(a).create(id,rows)
        syncFiles(a,cloud)
        assertFalse(cloud.entries.any{it.first.endsWith("m4a")})
        File(a,"$id.audiojob").writeText("up")
        syncFiles(a,cloud);syncFiles(b,cloud)
        assertFalse(File(b,"$id.m4a").exists())
        File(b,"$id.audiojob").writeText("down")
        syncFiles(b,cloud)
        assertEquals("audio",File(b,"$id.m4a").readText())
    }
    @Test fun simultaneousChangeConverges(){
        Journal(a).create(id,rows)
        syncFiles(a,cloud);syncFiles(b,cloud)
        Journal(a).add(id,"t0","사과");Journal(b).add(id,"t0","배")
        syncFiles(b,cloud);syncFiles(a,cloud);syncFiles(b,cloud)
        assertEquals(File(a,"$id.json").readText(),File(b,"$id.json").readText())
        assertEquals(3,Journal(a).events().size)
    }
    @Test fun outOfOrderReplay(){
        Journal(a).create(id,rows,JSONObject().put("1","이름"))
        Journal(a).add(id,"t0","수정본")
        val events=Journal(a).events().sortedByDescending{it.name}
        for(f in events+events)Journal(b).receive(f.name,f.readText())
        assertEquals(2,Journal(b).events().size)
        assertEquals("이름",Journal(b).names(id).getString("1"))
        assertTrue(File(b,"$id.json").readText().contains("수정본"))
    }
    @Test fun brokenAudioDoesNotReplaceOriginal(){
        val audio=File(a,"$id.m4a")
        audio.writeText("source")
        File(a,"$id.audiojob").writeText("up")
        syncFiles(a,cloud);syncFiles(b,cloud)
        cloud.entries[0]="$id.m4a" to byteArrayOf(0)
        File(b,"$id.audiojob").writeText("down")
        assertTrue(runCatching{syncFiles(b,cloud)}.isFailure)
        assertFalse(File(b,"$id.m4a").exists())
        assertEquals("source",audio.readText())
    }
    @Test fun invalidPathIgnored(){
        cloud.entries.add("../fake.evt" to byteArrayOf(0))
        syncFiles(a,cloud)
        assertEquals(0,cloud.reads)
    }
}
