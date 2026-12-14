package kr.woos.minutes

import android.content.Context
import org.json.JSONArray
import java.io.File
import java.util.Locale

internal fun selected(answer:String,size:Int):List<Int>{
    val ids=Regex("""\[([0-9]+)]""").findAll(answer).mapNotNull{it.groupValues[1].toIntOrNull()}
        .filter{it in 1..size}.distinct().take(4).sorted().toList()
    require(ids.isNotEmpty())
    return ids
}

internal object LocalAI {
    private external fun generate(path:String,input:ByteArray):ByteArray
    fun summarize(ctx:Context,rows:JSONArray,progress:(String)->Unit):String{
        progress("기기 내 AI 준비 중 · 처음에는 약 1.1GB의 여유 공간이 필요합니다.")
        System.loadLibrary("minutes")
        val model=File(ctx.noBackupFilesDir,"qwen3-1.7b-q4km.gguf")
        if(model.length()!=1107409472L){
            val tmp=File(model.parentFile,"qwen.tmp")
            ctx.assets.open("qwen.gguf").use{input->tmp.outputStream().use{input.copyTo(it,262144)}}
            check(tmp.length()==1107409472L && tmp.renameTo(model))
        }
        val groups=mutableListOf<MutableList<Pair<Int,String>>>()
        for(i in 0 until rows.length()){
            val row=rows.getJSONObject(i)
            for(line in row.getString("text").trim().chunked(500)){
                if(groups.isEmpty() || groups.last().sumOf{it.second.length+12}+line.length>1000)groups.add(mutableListOf())
                groups.last().add(row.getInt("sec") to line)
            }
        }
        require(groups.isNotEmpty())
        return "AI가 고른 주요 발언 · 전사 기준\n"+groups.mapIndexed{index,group->
            progress("AI 주요 발언 선택 중 · ${index+1} / ${groups.size}")
            val lines=group.mapIndexed{n,p->"[${n+1}] "+p.second.replace("<|","＜|")}.joinToString("\n")
            val prompt="""<|im_start|>system
Select up to four important statements covering final decisions and tasks. Exclude superseded suggestions. Reply ONLY with statement IDs like [2][3].<|im_end|>
<|im_start|>user
$lines /no_think<|im_end|>
<|im_start|>assistant
<think>

</think>

"""
            val answer=generate(model.path,prompt.toByteArray()).decodeToString()
            selected(answer,group.size).joinToString("\n"){n->
                val (sec,line)=group[n-1]
                "• %02d:%02d:%02d  %s".format(Locale.KOREA,sec/3600,sec/60%60,sec%60,line)
            }
        }.joinToString("\n")
    }
}
