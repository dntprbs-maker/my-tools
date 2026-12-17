package kr.woos.minutes

import android.content.res.AssetManager
import android.media.*
import com.k2fsa.sherpa.onnx.*
import java.nio.ByteOrder
import org.json.*
import kotlin.math.sqrt

// Decode one bounded window at a time, even for multi-hour sessions.
internal fun windows(path:String, consume:(FloatArray,Int)->Unit) {
    val ex=MediaExtractor()
    try {
        ex.setDataSource(path)
        ex.selectTrack(0)
        val fmt=ex.getTrackFormat(0)
        val codec=MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!)
        try {
            codec.configure(fmt,null,null,0)
            codec.start()
            val info=MediaCodec.BufferInfo()
            val samples=FloatArray(16000*WINDOW)
            var n=0
            var offset=0
            var ended=false
            while(true) {
                if(!ended) {
                    val i=codec.dequeueInputBuffer(10000)
                    if(i>=0) {
                        val size=ex.readSampleData(codec.getInputBuffer(i)!!,0)
                        ended=size<0
                        codec.queueInputBuffer(i,0,maxOf(0,size),maxOf(0L,ex.sampleTime),if(ended) 4 else 0)
                        if(!ended) ex.advance()
                    }
                }
                val j=codec.dequeueOutputBuffer(info,10000)
                if(j==MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val f=codec.outputFormat
                    check(f.getInteger("sample-rate")==16000 && f.getInteger("channel-count")==1)
                }
                if(j>=0) {
                    val pcm=codec.getOutputBuffer(j)!!.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                    while(pcm.hasRemaining()) {
                        samples[n++]=pcm.get()/32768f
                        if(n==samples.size) {
                            consume(samples,offset)
                            offset+=WINDOW
                            n=0
                        }
                    }
                    codec.releaseOutputBuffer(j,false)
                    if(info.flags and 4 != 0) break
                }
            }
            if(n>1600) consume(samples.copyOf(n),offset)
        } finally { codec.release() }
    } finally { ex.release() }
}

private fun similarity(x:FloatArray,y:FloatArray):Double {
    var dot=0.0
    var a=0.0
    var b=0.0
    for(i in x.indices) { dot+=x[i]*y[i]; a+=x[i]*x[i]; b+=y[i]*y[i] }
    return dot/sqrt(a*b+1e-12)
}

fun analyze(assets:AssetManager,path:String,progress:(String)->Unit):JSONArray {
    return analyzeStream(assets,progress){consume->windows(path,consume)}
}

internal const val WINDOW=30
internal fun analyzeStream(assets:AssetManager,progress:(String)->Unit,
                           feed:((FloatArray,Int)->Unit)->Unit):JSONArray {
    val rows=JSONArray()
    val voices=mutableListOf<FloatArray>()
    val emb=SpeakerEmbeddingExtractorConfig(model="speaker.onnx",numThreads=2)
    val diar=OfflineSpeakerDiarization(assets,OfflineSpeakerDiarizationConfig(
        segmentation=OfflineSpeakerSegmentationModelConfig(
            pyannote=OfflineSpeakerSegmentationPyannoteModelConfig(model="model.onnx"),numThreads=2),
        embedding=emb,clustering=FastClusteringConfig(numClusters=-1,threshold=0.5f)))
    val extractor=SpeakerEmbeddingExtractor(assets,emb)
    val speech=OfflineRecognizer(assets,OfflineRecognizerConfig(
        featConfig=FeatureConfig(sampleRate=16000,featureDim=80),
        modelConfig=OfflineModelConfig(senseVoice=OfflineSenseVoiceModelConfig(
            model="model.int8.onnx",language="auto",useInverseTextNormalization=true),
            tokens="tokens.txt",numThreads=3,modelType="sense_voice")))
    try {
        feed { wave,offset ->
            progress("화자 구분 중  ·  "+offset/60+"분부터")
            data class Turn(val start:Float,var end:Float,val speaker:Int)
            val segments=mutableListOf<Turn>()
            for(seg in diar.process(wave).sortedBy{it.start}) {
                val prev=segments.lastOrNull()
                if(prev!=null && prev.speaker==seg.speaker && seg.start-prev.end<1.25 && seg.end-prev.start<22)
                    prev.end=maxOf(prev.end,seg.end)
                else segments.add(Turn(seg.start,seg.end,seg.speaker))
            }
            fun slice(start:Float,end:Float)=wave.copyOfRange((start*16000).toInt().coerceIn(0,wave.size),(end*16000).toInt().coerceIn(0,wave.size))
            val ids=mutableMapOf<Int,Int>()
            // Map local labels to meeting-wide speakers using the longest example per voice.
            for((speaker,parts) in segments.groupBy{it.speaker}) {
                val part=parts.maxBy{it.end-it.start}
                val stream=extractor.createStream()
                val vector=try {
                    stream.acceptWaveform(slice(part.start,minOf(part.end,part.start+10)),16000)
                    stream.inputFinished()
                    if(extractor.isReady(stream)) extractor.compute(stream) else FloatArray(0)
                } finally { stream.release() }
                val best=voices.indices.filter{it !in ids.values && vector.isNotEmpty() && voices[it].size==vector.size}
                    .maxByOrNull{similarity(vector,voices[it])}
                ids[speaker]=if(best!=null && similarity(vector,voices[best])>0.5) best
                    else voices.size.also{voices.add(vector)}
            }
            for((index,part) in segments.withIndex()) {
                var start=part.start
                while(start<part.end-0.18f) {
                    progress("받아쓰기  ·  "+(index+1)+" / "+segments.size+"  ·  "+(offset+start.toInt())+"초")
                    val end=minOf(start+24,part.end)
                    val stream=speech.createStream()
                    val words=try {
                        stream.acceptWaveform(slice(start-0.12f,end+0.15f),16000)
                        speech.decode(stream)
                        speech.getResult(stream).text.trim()
                    } finally {stream.release()}
                    rows.put(JSONObject().put("sec",offset+start.toInt()).put("id",ids.getValue(part.speaker)+1)
                        .put("text",words.ifBlank{"[인식 어려움]"}))
                    start=end
                }
            }
        }
    } finally { speech.release(); extractor.release(); diar.release() }
    return rows
}

// Extract source sentences, preserving names, figures and uncertain wording.
fun minutes(rows:JSONArray):String {
    val lines=(0 until rows.length()).map{rows.getJSONObject(it).getString("text")}.flatMap{it.split(Regex("(?<=[.!?다요])\\s+"))}.distinct().filterNot{it.isBlank()||it.startsWith("[")}
    if(lines.isEmpty()) return "인식한 발언이 없습니다. 원본을 확인해 주세요."
    val words=Regex("[가-힣A-Za-z0-9]{2,}")
    val freq=lines.flatMap{words.findAll(it).map{m->m.value}}.groupingBy{it}.eachCount()
    val top=lines.indices.sortedByDescending{i->words.findAll(lines[i]).sumOf{freq.getValue(it.value).toDouble()}/sqrt(lines[i].length+1.0)}.take(4).sorted().map{lines[it]}
    fun section(name:String,content:List<String>)="◆  "+name+"\n"+content.joinToString("\n"){"•  "+it}
    return listOf("핵심 발언" to top,"결정 관련 발언" to lines.filter{Regex("결정|확정|하기로|합의|승인").containsMatchIn(it)},
        "할 일 후보" to lines.filter{Regex("까지|주세요|담당|해야|할게|보내겠|준비하겠").containsMatchIn(it)})
        .filter{it.second.isNotEmpty()}.joinToString("\n\n"){section(it.first,it.second)}
}
