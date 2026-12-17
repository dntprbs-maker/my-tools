package kr.woos.minutes

import android.content.Context
import android.media.*
import android.os.*
import java.io.File
import java.nio.ByteOrder
import java.util.concurrent.*
import org.json.JSONArray

// Never block the recorder on recognition. On overload resume from the saved AAC.
internal class Live(private val context:Context,private val file:File,private val progress:(String)->Unit){
    private val queue=ArrayBlockingQueue<FloatArray>(2)
    private var samples=FloatArray(16000*WINDOW)
    private var size=0
    @Volatile private var deferred=false
    @Volatile private var closed=false
    @Volatile private var cancelled=false
    @Volatile var doneSeconds=0
        private set
    private val power=context.getSystemService(PowerManager::class.java)
    private fun hot()=Build.VERSION.SDK_INT>=29 && power.currentThermalStatus>=PowerManager.THERMAL_STATUS_SEVERE
    private val result=FutureTask<JSONArray>{
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
        analyzeStream(context.assets,progress){consume->
            while(!cancelled){
                if(!closed && hot()){
                    deferred=true
                    Thread.sleep(500)
                    continue
                }
                val block=queue.poll(200,TimeUnit.MILLISECONDS)
                if(block!=null){
                    consume(block,doneSeconds)
                    doneSeconds+=block.size/16000
                }else if(closed && queue.isEmpty())break
            }
            if(deferred && !cancelled){
                val resume=doneSeconds
                windows(file.path){wave,offset->if(offset>=resume)consume(wave,offset)}
            }
        }
    }
    init{Thread(result,"meeting-analysis").start()}
    fun send(data:ShortArray,n:Int){
        if(deferred || result.isDone)return
        for(i in 0 until n){
            samples[size++]=data[i]/32768f
            if(size==samples.size){
                if(!queue.offer(samples)){deferred=true;return}
                samples=FloatArray(samples.size)
                size=0
            }
        }
    }
    fun finish(){
        if(!deferred && size>1600 && !queue.offer(samples.copyOf(size)))deferred=true
        closed=true
    }
    fun await():JSONArray=result.get()
    fun cancel(){cancelled=true;result.cancel(true)}
}

internal class Aac(private val file:File):java.io.Closeable{
    private val codec=MediaCodec.createEncoderByType("audio/mp4a-latm")
    private val mux=MediaMuxer(file.path,MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    private var track=-1
    private var count=0L
    private val info=MediaCodec.BufferInfo()
    fun start(){
        val fmt=MediaFormat.createAudioFormat("audio/mp4a-latm",16000,1)
        fmt.setInteger(MediaFormat.KEY_AAC_PROFILE,MediaCodecInfo.CodecProfileLevel.AACObjectLC)
        fmt.setInteger(MediaFormat.KEY_BIT_RATE,64000)
        codec.configure(fmt,null,null,MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
    }
    fun write(data:ShortArray,n:Int){
        var pos=0
        val end=n==0
        var sent=false
        val limit=SystemClock.elapsedRealtime()+5000
        do{
            check(SystemClock.elapsedRealtime()<limit)
            if(!sent){
                val i=codec.dequeueInputBuffer(10000)
                if(i>=0){
                    val buf=codec.getInputBuffer(i)!!.order(ByteOrder.nativeOrder()).asShortBuffer()
                    val len=minOf(n-pos,buf.remaining())
                    buf.put(data,pos,len)
                    codec.queueInputBuffer(i,0,len*2,count*1000000/16000,if(end)MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                    count+=len
                    pos+=len
                    sent=pos==n
                }
            }
            while(true){
                val j=codec.dequeueOutputBuffer(info,if(end)10000 else 0)
                if(j==MediaCodec.INFO_OUTPUT_FORMAT_CHANGED){
                    track=mux.addTrack(codec.outputFormat)
                    mux.start()
                }else if(j>=0){
                    if(info.size>0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG==0)
                        mux.writeSampleData(track,codec.getOutputBuffer(j)!!,info)
                    codec.releaseOutputBuffer(j,false)
                    if(info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM!=0)return
                }else break
            }
        }while(!sent || end)
    }
    override fun close(){
        try{codec.release()}finally{try{if(track>=0)mux.stop()}finally{mux.release()}}
    }
}
