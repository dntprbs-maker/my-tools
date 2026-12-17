package kr.woos.minutes

import android.app.Activity
import android.content.*
import android.os.*
import java.io.File

// Isolated synthetic input. No microphone, account or user recordings.
class Bench:Activity(){
    private fun log(s:String)=android.util.Log.i("MinutesBench",s)
    override fun onCreate(b:Bundle?){
        super.onCreate(b)
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        Thread{
            try{runTest()}catch(e:Throwable){android.util.Log.e("MinutesBench","failed",e)}
            finally{runOnUiThread{finish()}}
        }.start()
    }
    private fun runTest(){
        val src=File(cacheDir,"sample.m4a")
        assets.open("sample.m4a").use{a->src.outputStream().use{a.copyTo(it)}}
        val blocks=mutableListOf<ShortArray>()
        windows(src.path){wave,_->blocks.add(ShortArray(wave.size){(wave[it]*32768).toInt().toShort()})}
        val pcm=blocks.reduce{a,b->a+b}
        val bm=getSystemService(BatteryManager::class.java)
        val pm=getSystemService(PowerManager::class.java)
        for(enabled in listOf(false,true)){
            val dst=File(cacheDir,"bench$enabled.m4a")
            val t=SystemClock.elapsedRealtime()
            val cpu=android.os.Process.getElapsedCpuTime()
            fun elapsed()=SystemClock.elapsedRealtime()-t
            fun report(event:String){
                val state=registerReceiver(null,IntentFilter(Intent.ACTION_BATTERY_CHANGED))!!
                val thermal=if(Build.VERSION.SDK_INT>=29)pm.currentThermalStatus else -1
                log("$enabled $event ms=${elapsed()} cpu=${android.os.Process.getElapsedCpuTime()-cpu} temp=${state.getIntExtra("temperature",-1)} thermal=$thermal current=${bm.getIntProperty(2)} charge=${bm.getIntProperty(1)} level=${bm.getIntProperty(4)}")
            }
            report("start")
            val worker=if(enabled)Live(this,dst){} else null
            val buf=ShortArray(1024)
            Aac(dst).use{out->
                out.start()
                var pos=0
                var next=160000
                while(pos<16000*95){
                    val n=minOf(buf.size,16000*95-pos)
                    for(i in 0 until n)buf[i]=pcm[(pos+i)%pcm.size]
                    pos+=n
                    SystemClock.sleep(maxOf(0L,pos/16L-elapsed()))
                    out.write(buf,n)
                    worker?.send(buf,n)
                    if(pos>=next){
                        report("done=${worker?.doneSeconds}")
                        next+=160000
                    }
                }
                out.write(buf,0)
            }
            worker?.finish()
            report("stop done=${worker?.doneSeconds}")
            if(worker!=null){
                val rows=worker.await()
                report("rows=${rows.length()}")
                check(rows.length()>0)
                check((1 until rows.length()).all{rows.getJSONObject(it).getInt("sec")>=rows.getJSONObject(it-1).getInt("sec")})
            }
            var count=0
            windows(dst.path){wave,_->count+=wave.size}
            log("decoded samples=$count")
            check(kotlin.math.abs(count-95*16000)<3200)
        }
        log("PASS")
    }
}
