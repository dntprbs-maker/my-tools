package kr.woos.minutes

import android.app.*
import android.content.*
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.media.MediaPlayer
import android.os.*
import android.view.*
import android.widget.*
import java.io.File
import java.text.SimpleDateFormat
import java.util.*
import org.json.JSONArray

class Home:Activity() {
    private lateinit var column:LinearLayout
    private lateinit var scroll:ScrollView
    private val ink=Color.rgb(23,41,50)
    private val teal=Color.rgb(0,106,95)
    private val muted=Color.rgb(81,102,109)
    private val bg=Color.rgb(243,247,246)
    private val red=Color.rgb(193,51,65)
    private val prefs by lazy{getSharedPreferences("names",0)}
    private var detail=0L
    private var player:MediaPlayer?=null
    private var timer:TextView?=null
    private var seek:SeekBar?=null
    private var playButton:TextView?=null
    private var state=""
    private val handler=Handler(Looper.getMainLooper())
    private fun dp(x:Int)=(x*resources.displayMetrics.density).toInt()
    private fun stamp(s:Int)="%02d:%02d:%02d".format(s/3600,s/60%60,s%60)
    private fun title(id:Long)=if(id==1L) "예제 회의 · 두 목소리" else SimpleDateFormat("M월 d일 (E)  HH:mm",Locale.KOREA).format(Date(id))
    private fun file(id:Long,ext:String)=File(filesDir,"$id.$ext")
    private fun label(s:String,size:Int=16,color:Int=ink,bold:Boolean=false,fill:Int=0,action:(()->Unit)?=null):TextView {
        val v=TextView(this)
        v.text=s
        v.textSize=size.toFloat()
        v.setTextColor(color)
        if(bold) v.setTypeface(Typeface.DEFAULT,Typeface.BOLD)
        v.setLineSpacing(dp(3).toFloat(),1f)
        val pad=if(fill!=0) dp(18) else 0
        v.setPadding(pad,if(fill!=0) dp(16) else dp(5),pad,if(fill!=0) dp(16) else dp(5))
        if(fill!=0) v.background=GradientDrawable().apply{setColor(fill);cornerRadius=dp(18).toFloat()}
        if(action!=null) {
            v.minHeight=dp(48)
            v.gravity=Gravity.CENTER_VERTICAL
            v.setOnClickListener{action()}
        }
        column.addView(v,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(8)})
        return v
    }
    private fun button(s:String,color:Int,action:()->Unit)=label(s,18,Color.WHITE,true,color,action).apply{gravity=Gravity.CENTER}
    private fun toast(s:String)=Toast.makeText(this,s,Toast.LENGTH_SHORT).show()
    override fun onCreate(b:Bundle?) {
        super.onCreate(b)
        window.statusBarColor=bg
        window.navigationBarColor=bg
        window.decorView.systemUiVisibility=View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        scroll=ScrollView(this).apply{setBackgroundColor(bg)}
        column=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
        scroll.addView(column)
        setContentView(scroll)
        column.setPadding(dp(21),dp(26),dp(21),dp(32))
        if(Build.VERSION.SDK_INT>=35) scroll.setOnApplyWindowInsetsListener{v,w->
            val inset=w.getInsets(WindowInsets.Type.systemBars())
            v.setPadding(inset.left,inset.top,inset.right,inset.bottom); w
        }
        detail=b?.getLong("detail")?:0L
    }
    override fun onSaveInstanceState(out:Bundle){out.putLong("detail",detail);super.onSaveInstanceState(out)}
    private val tick=object:Runnable {
        override fun run(){
            val key="$detail/${Session.active}/${Session.recording}"
            if(state!=key) render()
            if(Session.active!=0L) timer?.text=if(Session.recording) stamp(((SystemClock.elapsedRealtime()-Session.since)/1000).toInt()) else Session.status
            player?.let{p->
                seek?.progress=p.currentPosition
                val time=stamp(p.currentPosition/1000)+"   /   "+stamp(p.duration/1000)
                if(timer?.text!=time) timer?.text=time
            }
            handler.postDelayed(this,400)
        }
    }
    override fun onResume(){super.onResume();tick.run()}
    override fun onPause(){handler.removeCallbacks(tick);super.onPause()}
    override fun onStop(){player?.pause();playButton?.text="▶   재생";super.onStop()}
    override fun onDestroy(){player?.release();super.onDestroy()}
    override fun onBackPressed(){if(detail!=0L){detail=0; render()}else super.onBackPressed()}
    private fun begin(retry:Long=0L) {
        if(Session.active!=0L) return
        if(retry==0L && checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)!=0){
            requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO),42)
            return
        }
        detail=0
        state="pending"
        startForegroundService(Intent(this,Session::class.java).putExtra("retry",retry))
    }
    override fun onRequestPermissionsResult(code:Int,p:Array<out String>,g:IntArray){
        super.onRequestPermissionsResult(code,p,g)
        if(code==42 && g.firstOrNull()==0) begin() else toast("녹음하려면 설정에서 마이크 권한을 허용해 주세요.")
    }
    private fun render(){
        state="$detail/${Session.active}/${Session.recording}"
        player?.release();player=null;timer=null;seek=null
        column.removeAllViews()
        scroll.scrollTo(0,0)
        if(detail!=0L){showMeeting(detail);return}
        label("●   이 휴대폰에만 저장",13,teal,true)
        label("회의수첩",32,ink,true)
        val busy=Session.active!=0L
        val rec=Session.recording
        if(!busy || rec){
            label(if(rec)"녹음 중" else "새 회의",16,if(rec)red else muted,true)
            timer=label("00:00:00",40,ink,true,Color.WHITE).apply{gravity=Gravity.CENTER;typeface=Typeface.MONOSPACE}
            if(rec) button("■    종료하고 회의록 만들기",red){
                startService(Intent(this,Session::class.java).setAction("stop"))
            } else button("●    녹음 시작",teal){begin()}
            label(if(rec)"화면을 꺼도 계속 녹음합니다. 끝나면 직접 종료해 주세요." else "참석자에게 녹음 사실을 알려 주세요.\n한국어 · 시간당 약 29MB",14,muted)
        } else {
            label("회의록 작성 중",23,ink,true)
            timer=label(Session.status,16,teal,true,Color.WHITE)
            label("원본은 저장했습니다. 분석이 끝날 때까지 앱을 강제 종료하지 마세요.",14,muted)
        }
        if(!busy && Session.status.isNotBlank()) label(Session.status,15,teal,true)
        label("회의 기록",21,ink,true)
        val ids=filesDir.listFiles().orEmpty().filter{it.extension=="m4a"}.mapNotNull{it.nameWithoutExtension.toLongOrNull()}.filter{it!=Session.active}.sortedDescending()
        if(ids.isEmpty()) label("녹음을 마치면 여기에 표시됩니다.",15,muted,false,Color.WHITE)
        for(id in ids){
            val sub=if(file(id,"json").exists()) "회의록 보기" else "원본 듣기 · 분석 다시 시도"
            label(title(id)+"\n"+sub+"   ›",16,ink,true,Color.WHITE,if(busy)null else {{detail=id;render()}})
        }
        if(!busy && 1L !in ids) label("예제 음성으로 시험하기   ›",15,teal,true){
            assets.open("sample.m4a").use{input->file(1,"m4a").outputStream().use{input.copyTo(it)}}
            begin(1)
        }
    }
    private fun showMeeting(id:Long) {
        label("‹   회의 목록",16,teal,true){detail=0;render()}
        label(title(id),24,ink,true)
        if(id==1L) label("시험용 합성 음성 · 한국어 → 영어 → 한국어\n영어 구간은 한국어 받아쓰기가 부정확할 수 있습니다.",14,muted)
        try {
            val p=MediaPlayer()
            player=p
            p.setDataSource(file(id,"m4a").path)
            p.prepare()
            timer=label("",15,muted)
            seek=SeekBar(this).apply{
                max=p.duration
                setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener{
                    override fun onStartTrackingTouch(v:SeekBar){}
                    override fun onStopTrackingTouch(v:SeekBar){}
                    override fun onProgressChanged(v:SeekBar,n:Int,user:Boolean){if(user)p.seekTo(n)}
                })
                column.addView(this,LinearLayout.LayoutParams(-1,dp(48)))
            }
            playButton=button("▶   재생",teal){
                if(p.isPlaying){p.pause();playButton?.text="▶   재생"}else{p.start();playButton?.text="Ⅱ   일시정지"}
            }
            p.setOnCompletionListener{playButton?.text="▶   재생"}
        }catch(e:Exception){player?.release();player=null;label("이 녹음은 재생할 수 없습니다.",16,red)}
        val rows=runCatching{JSONArray(file(id,"json").readText())}.getOrNull()
        if(rows==null){button("회의록 다시 만들기",ink){player?.release();player=null;begin(id)};return}
        label("회의록 초안",21,ink,true)
        label(minutes(rows),16,ink,false,Color.WHITE)
        label("자동 발췌한 내용입니다. 중요한 결정과 숫자는 녹음에서 확인하세요.",14,muted)
        if(id==1L) label("예제 다시 분석   ›",15,teal,true){begin(id)}
        val parts=(0 until rows.length()).map{rows.getJSONObject(it)}
        fun name(n:Int)=prefs.getString("$id-$n","화자 $n")!!
        label("화자 이름",20,ink,true)
        for(n in parts.map{it.getInt("id")}.distinct()){
            label(name(n)+"     ·     이름 변경",16,teal,true,Color.WHITE){
                val input=EditText(this).apply{setText(name(n));setSingleLine();selectAll()}
                AlertDialog.Builder(this).setTitle("이 회의의 같은 화자 모두 변경").setView(input)
                    .setNegativeButton("취소",null).setPositiveButton("적용"){_,_->
                        prefs.edit().putString("$id-$n",input.text.toString().trim().take(30).ifBlank{"화자 $n"}).apply()
                        render()
                    }.show()
            }
        }
        label("전체 대화",21,ink,true)
        label("누르면 해당 부분 재생 · 길게 누르면 문장 수정",14,muted)
        for(row in parts){
            val sec=row.getInt("sec")
            label(name(row.getInt("id"))+"   ·   "+stamp(sec)+"\n"+row.getString("text"),16,ink,false,Color.WHITE){
                player?.let{it.seekTo(sec*1000);it.start();playButton?.text="Ⅱ   일시정지"}
            }.setOnLongClickListener{
                val input=EditText(this).apply{setText(row.getString("text"))}
                AlertDialog.Builder(this).setTitle("발언 수정 · 원본 음성은 유지됩니다").setView(input)
                    .setNegativeButton("취소",null).setPositiveButton("저장"){_,_->
                        val value=input.text.toString().trim()
                        if(value.isNotEmpty()) {
                            row.put("text",value)
                            runCatching{
                                val tmp=file(id,"part")
                                tmp.writeText(rows.toString())
                                check(tmp.renameTo(file(id,"json")))
                            }.onFailure{toast("저장 공간을 확인하세요.")}
                            render()
                        }
                    }.show()
                true
            }
        }
    }
}
