package kr.woos.minutes

import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.media.MediaRecorder
import android.os.*
import java.io.File

class Session:Service() {
    companion object {
        @Volatile var active=0L
        @Volatile var recording=false
        @Volatile var status=""
        var since=0L
    }
    private var mic:MediaRecorder?=null
    private var lock:PowerManager.WakeLock?=null
    override fun onBind(i:Intent?)=null
    private fun foreground(rec:Boolean) {
        val channel="session"
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(channel,"녹음과 회의록",NotificationManager.IMPORTANCE_LOW))
        val note=Notification.Builder(this,channel).setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle(if(rec) "회의 녹음 중" else "회의록 작성 중")
            .setContentText(if(rec) "눌러서 녹음 종료" else "이 휴대폰에서 처리하고 있습니다")
            .setContentIntent(PendingIntent.getActivity(this,0,Intent(this,Home::class.java),PendingIntent.FLAG_IMMUTABLE))
            .setOngoing(true).build()
        if(Build.VERSION.SDK_INT>=30) startForeground(2,note,if(rec) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            else if(Build.VERSION.SDK_INT>=35) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING else ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else startForeground(2,note)
    }
    override fun onStartCommand(i:Intent?,flags:Int,startId:Int):Int {
        try {
            if(i?.action=="stop") {
                if(!recording) return START_NOT_STICKY
                recording=false
                mic!!.stop()
                mic!!.release()
                mic=null
                process()
            } else if(active==0L) {
                val retry=i?.getLongExtra("retry",0)?:0L
                active=if(retry==0L) System.currentTimeMillis() else retry
                lock=getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"minutes:session").apply{acquire()}
                if(retry!=0L) process() else {
                    foreground(true)
                    check(filesDir.usableSpace>32_000_000)
                    mic=MediaRecorder()
                    mic!!.apply {
                        setAudioSource(MediaRecorder.AudioSource.MIC)
                        setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                        setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                        setAudioChannels(1)
                        setAudioSamplingRate(16000)
                        setAudioEncodingBitRate(64000)
                        setOutputFile(File(space(),"$active.m4a"))
                        setOnErrorListener{_,_,_->finishWork("녹음 중단 · 저장 공간과 마이크를 확인하세요.")}
                        prepare()
                        start()
                    }
                    since=SystemClock.elapsedRealtime()
                    status=""
                    recording=true
                }
            }
        } catch(e:Exception) {
            android.util.Log.e("Minutes","session",e)
            finishWork("녹음을 처리하지 못했습니다. 권한과 저장 공간을 확인하세요.")
        }
        return START_NOT_STICKY
    }
    private fun process() {
        foreground(false)
        status="음성 모델 준비 중"
        val id=active
        Thread {
            val message=try {
                val result=analyze(assets,File(space(),"$id.m4a").path){ status=it }
                if(accountId.isNotBlank() && id!=1L){
                    Journal(space()).create(id,result)
                    queue()
                }else File(space(),"$id.json").safeWrite(result.toString())
                "회의록 저장 완료"
            } catch(e:Exception) {
                android.util.Log.e("Minutes","analysis",e)
                "분석 실패 · 녹음 목록에서 다시 시도하세요."
            }
            Handler(mainLooper).post{finishWork(message)}
        }.start()
    }
    private fun finishWork(msg:String) {
        status=msg
        recording=false
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }
    override fun onDestroy() {
        mic?.release()
        lock?.let{if(it.isHeld) it.release()}
        recording=false
        active=0L
        super.onDestroy()
    }
}
