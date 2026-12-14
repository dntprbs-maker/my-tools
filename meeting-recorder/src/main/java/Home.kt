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

internal fun needsChoice(owner:String,deviceOnly:Boolean,active:Long)=
    owner.isBlank() && !deviceOnly && active==0L

class Home:Activity() {
    private lateinit var column:LinearLayout
    private lateinit var scroll:ScrollView
    private val ink=Color.rgb(23,41,50)
    private val teal=Color.rgb(0,106,95)
    private val muted=Color.rgb(81,102,109)
    private val bg=Color.rgb(243,247,246)
    private val red=Color.rgb(193,51,65)
    private val prefs by lazy{getSharedPreferences("names",0)}
    private val login by lazy{Login(this)}
    private var local=false
    private var textOpen=false
    private var audioOpen=false
    private var corrected=false
    private var recorder=false
    private var preferences=false
    private lateinit var nav:LinearLayout
    private var month=""
    private var limit=10
    private var listY=0
    private var showingList=false
    private var lastNotice=""
    private val synced get()=accountId.isNotBlank() && !local
    private val folder get()=if(local)filesDir else space()
    private var detail=0L
    private var player:MediaPlayer?=null
    private var timer:TextView?=null
    private var seek:SeekBar?=null
    private var playButton:TextView?=null
    private var state=""
    private val handler=Handler(Looper.getMainLooper())
    private fun dp(x:Int)=(x*resources.displayMetrics.density).toInt()
    private fun stamp(s:Int)="%02d:%02d:%02d".format(s/3600,s/60%60,s%60)
    private fun title(id:Long)=if(id==1L || id==1800000000001L) "예제 회의 · 두 목소리" else SimpleDateFormat("yyyy년 M월 d일 회의  ·  HH:mm",Locale.KOREA).format(Date(id))
    private fun file(id:Long,ext:String)=File(folder,"$id.$ext")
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
        nav=LinearLayout(this).apply{
            setBackgroundColor(Color.WHITE)
            setPadding(dp(10),dp(7),dp(10),dp(7))
            elevation=dp(6).toFloat()
        }
        val root=LinearLayout(this).apply{
            orientation=LinearLayout.VERTICAL
            setBackgroundColor(bg)
            addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
            addView(nav,LinearLayout.LayoutParams(-1,-2))
        }
        setContentView(root)
        column.setPadding(dp(21),dp(26),dp(21),dp(32))
        if(Build.VERSION.SDK_INT>=35) root.setOnApplyWindowInsetsListener{v,w->
            val inset=w.getInsets(WindowInsets.Type.systemBars())
            v.setPadding(inset.left,inset.top,inset.right,inset.bottom); w
        }
        if(b?.getString("owner")==accountId){
            detail=b.getLong("detail")
            local=b.getBoolean("local")
            textOpen=b.getBoolean("textOpen");audioOpen=b.getBoolean("audioOpen");corrected=b.getBoolean("corrected")
            recorder=b.getBoolean("recorder")
            preferences=b.getBoolean("prefs")
            month=b.getString("month").orEmpty()
            limit=b.getInt("limit",10)
            listY=b.getInt("listY")
        }
    }
    override fun onSaveInstanceState(out:Bundle){out.putBoolean("prefs",preferences)
        out.putString("month",month)
        out.putInt("limit",limit)
        out.putInt("listY",if(showingList)scroll.scrollY else listY)
        out.putBoolean("textOpen",textOpen);out.putBoolean("audioOpen",audioOpen);out.putBoolean("corrected",corrected);out.putBoolean("recorder",recorder);out.putLong("detail",detail);out.putString("owner",accountId);out.putBoolean("local",local);super.onSaveInstanceState(out)}
    private val tick=object:Runnable {
        override fun run(){
            val key="$detail/${Session.active}/${Session.recording}/${if(detail==0L) CloudWorker.revision else 0}"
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
    override fun onResume(){super.onResume();if(accountId.isNotEmpty())queue();tick.run()}
    override fun onPause(){handler.removeCallbacks(tick);super.onPause()}
    override fun onStop(){player?.pause();playButton?.text="▶   재생";super.onStop()}
    override fun onDestroy(){player?.release();super.onDestroy()}
    override fun onBackPressed(){when{
        detail!=0L->{detail=0;render()}
        local->{local=false;render()}
        preferences->{preferences=false;render()}
        recorder->{recorder=false;render()}

        else->super.onBackPressed()
    }}
    private fun begin(retry:Long=0L) {
        if(Session.active!=0L) return
        if(retry==0L && checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)!=0){
            requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO),42)
            return
        }
        detail=0
        if(retry==0L){month="";limit=10;listY=0}
        state="pending"
        startForegroundService(Intent(this,Session::class.java).putExtra("retry",retry))
    }
    override fun onRequestPermissionsResult(code:Int,p:Array<out String>,g:IntArray){
        super.onRequestPermissionsResult(code,p,g)
        if(code==42 && g.firstOrNull()==0) begin() else toast("녹음하려면 설정에서 마이크 권한을 허용해 주세요.")
    }
    private fun chooseMode(){
        val icon=ImageView(this).apply{setImageDrawable(applicationInfo.loadIcon(packageManager))}
        column.addView(icon,LinearLayout.LayoutParams(dp(64),dp(64)).apply{bottomMargin=dp(10)})
        label("회의수첩",32,ink,true)
        label("어떻게 사용하시겠어요?",21,ink,true)
        label("두 방식 모두 녹음과 회의록 작성이 가능합니다.",15,muted)
        label("여러 휴대폰에서 보기",17,teal,true)
        label("새 회의의 전체 발언과 화자 이름, 수정 내용을 구글 드라이브에 동기화합니다. 기존 회의와 녹음 원본은 선택할 때만 올립니다.",15,muted)
        button("구글로 로그인",teal){login.pick()}
        label("이 휴대폰에만 저장",17,ink,true).apply{setPadding(0,dp(18),0,dp(5))}
        label("녹음과 회의록이 이 휴대폰에만 남습니다. 앱을 삭제하면 기기에 저장된 기록도 사라집니다.",15,muted)
        button("로그인 없이 사용",ink){
            settings.edit().remove("pending").putBoolean("deviceOnly",true).apply()
            changedAccount()
        }
        label("선택은 기억됩니다. 설정에서 로그인하거나 로그아웃할 수 있습니다.",14,muted)
    }

    private fun navigation(){
        nav.visibility=View.VISIBLE
        nav.removeAllViews()
        val icons=intArrayOf(R.drawable.tab_notes,R.drawable.tab_mic,R.drawable.tab_settings)
        val selected=if(recorder)1 else if(preferences)2 else 0
        listOf("회의 목록","녹음","설정").forEachIndexed{i,name->
            val on=i==selected
            val tint=if(on)teal else muted
            nav.addView(TextView(this).apply{
                text=name
                textSize=14f
                gravity=Gravity.CENTER
                setTextColor(tint)
                isSelected=on
                val icon=getDrawable(icons[i])!!.mutate().apply{setTint(tint)}
                setCompoundDrawablesWithIntrinsicBounds(null,icon,null,null)
                compoundDrawablePadding=dp(4)
                setPadding(0,dp(8),0,dp(8))
                if(on){
                    setTypeface(Typeface.DEFAULT,Typeface.BOLD)
                    background=GradientDrawable().apply{setColor(0xffdef3ec.toInt());cornerRadius=dp(18).toFloat()}
                }
                setOnClickListener{
                    if(on){scroll.smoothScrollTo(0,0);return@setOnClickListener}
                    preferences=i==2;recorder=i==1;render()
                }
            },LinearLayout.LayoutParams(0,-2,1f))
        }
    }
    private fun render(){
        if(showingList)listY=scroll.scrollY
        showingList=false
        nav.visibility=View.GONE
        state="$detail/${Session.active}/${Session.recording}/${if(detail==0L) CloudWorker.revision else 0}"
        player?.release();player=null;timer=null;seek=null
        column.removeAllViews()
        scroll.scrollTo(0,0)
        if(needsChoice(accountId,settings.getBoolean("deviceOnly",false),Session.active)){
            chooseMode()
            return
        }
        if(detail!=0L){showMeeting(detail);return}
        if(local){
            label("‹   설정으로 돌아가기",16,teal,true){local=false;render()}
            label("이 휴대폰의 기존 회의",23,ink,true)
            listMeetings(true)
            return
        }
        val busy=Session.active!=0L
        val rec=Session.recording
        if(busy){recorder=false;preferences=false}else navigation()
        if(!busy && preferences){
            label("설정",30,ink,true)
            label("계정 및 동기화",15,teal,true)
            if(synced){
                label(settings.getString("email","").orEmpty(),16,ink,true)
                label(settings.getString("message","동기화 대기").orEmpty()+"\n계정 관리   ›",16,ink,true,Color.WHITE){manage()}
                label("이 휴대폰의 기존 회의 가져오기   ›",16,ink,true,Color.WHITE){local=true;render()}
            }else{
                label("이 휴대폰에만 저장 중",16,muted)
                label("구글 로그인   ›",16,ink,true,Color.WHITE){connect()}
            }
            label("회의 요약",15,teal,true)

            val modes=arrayOf("AI 자동 요약","필요할 때만 AI 요약","빠른 발췌")
            label("요약 설정   ·   "+modes[settings.getInt("mode",0)]+"  ›",16,ink,true,Color.WHITE){
                AlertDialog.Builder(this).setTitle("새 회의 요약 · 기기 내 Qwen3 1.7B")
                    .setItems(modes){_,n->settings.edit().putInt("mode",n).apply();render()}
                    .setNegativeButton("취소",null).show()
            }
            if(!synced && !file(1,"m4a").exists())label("예제 음성으로 시험하기   ›",15,teal,true){
                assets.open("sample.m4a").use{input->file(1,"m4a").outputStream().use{input.copyTo(it)}}
                begin(1)
            }
        }else if(!busy && !recorder){
            label("회의 목록",30,ink,true)
            if(Session.status.isNotBlank() && lastNotice!=Session.status){
                lastNotice=Session.status
                toast(lastNotice)
            }
            listMeetings(false)
        }else if(!busy || rec){
            label(if(rec)"녹음 중" else "새 녹음",30,if(rec)red else ink,true)
            label(SimpleDateFormat("yyyy년 M월 d일 EEEE",Locale.KOREA).format(Date()),16,muted)

            timer=label("00:00:00",40,ink,true,Color.WHITE).apply{gravity=Gravity.CENTER;typeface=Typeface.MONOSPACE}
            if(rec) button("■    종료하고 회의록 만들기",red){
                startService(Intent(this,Session::class.java).setAction("stop"))
            } else button("●    녹음 시작",teal){begin()}
            label(if(rec)"화면을 꺼도 계속 녹음합니다. 끝나면 직접 종료해 주세요." else "참석자에게 녹음 사실을 알려 주세요.\n자동 언어 감지 · 시간당 약 29MB",14,muted)
        } else {
            label("회의록 작성 중",23,ink,true)
            timer=label(Session.status,16,teal,true,Color.WHITE)
            label("원본은 저장했습니다. 분석이 끝날 때까지 앱을 강제 종료하지 마세요.",14,muted)
        }
    }
    private fun listMeetings(importing:Boolean){
        val ids=folder.listFiles().orEmpty().filter{it.extension in setOf("json","m4a")}
            .mapNotNull{it.nameWithoutExtension.toLongOrNull()}.distinct().filter{it!=Session.active}.sortedDescending()
        val page=meetingPage(ids,if(importing)"" else month,if(importing)Int.MAX_VALUE else limit)
        if(!importing){
            showingList=true
            month=page.month
            val filters=listOf("전체 기간")+page.months
            if(ids.isNotEmpty())label((month.ifEmpty{"전체 기간"})+"   ▾      "+page.count+"건",16,teal,true){
                AlertDialog.Builder(this).setTitle("회의 월 선택")
                    .setItems(filters.toTypedArray()){_,n->
                        month=if(n==0)"" else filters[n]
                        limit=10;scroll.scrollTo(0,0);render()
                    }.show()
            }
        }
        if(ids.isEmpty()) label("녹음을 마치면 여기에 회의가 표시됩니다.",15,muted,false,Color.WHITE)
        for(id in page.ids){
            val sub=when{
                !file(id,"json").exists()->"원본 듣기 · 분석 다시 시도"
                !file(id,"m4a").exists()->"요약본 · 전사 원본"
                else->"요약본 · 전사 원본 · 음성"
            }
            label(title(id)+"\n"+sub+"   ›",16,ink,true,Color.WHITE){
                detail=id;textOpen=false;audioOpen=false;corrected=false;render()
            }
        }
        if(!importing){
            if(page.count>page.ids.size)label("더 보기   ·   ${page.ids.size} / ${page.count}건",16,teal,true,Color.WHITE){
                limit+=10;render()
            }.gravity=Gravity.CENTER
            scroll.post{if(showingList)scroll.scrollTo(0,listY)}
        }
    }

    fun notice(s:String)=toast(s)
    fun changedAccount(){showingList=false;listY=0;month="";limit=10;preferences=false;detail=0;local=false;recorder=false;Session.status="";render()}
    override fun onActivityResult(code:Int,result:Int,data:Intent?){
        super.onActivityResult(code,result,data)
        if(code==310 || code==311)login.result(code,result,data)
    }
    private fun connect(){
        AlertDialog.Builder(this).setTitle("구글 드라이브 연결")
            .setMessage("새 회의의 전체 발언과 화자 이름, 수정 내역을 선택한 계정의 앱 전용 공간에 자동 저장합니다. 기존 회의와 녹음 원본은 직접 선택할 때만 올라갑니다.")
            .setNegativeButton("취소",null).setPositiveButton("계정 선택"){_,_->login.pick()}.show()
    }
    private fun manage(){
        AlertDialog.Builder(this).setTitle(settings.getString("email",""))
            .setItems(arrayOf("지금 동기화","구글 계정 다시 연결","로그아웃")){_,i->
                when(i){
                    0->{queue();toast("인터넷에 연결되면 동기화합니다.")}
                    1->connect()
                    else->AlertDialog.Builder(this).setTitle("로그아웃할까요?")
                        .setMessage("이 계정의 기록은 폰에 남지만 목록에서 숨겨집니다. 전송 대기 중인 수정은 같은 계정으로 다시 로그인하면 이어집니다.")
                        .setNegativeButton("취소",null).setPositiveButton("로그아웃"){_,_->logout();changedAccount()}.show()
                }
            }.show()
    }
    private fun audioOptions(id:Long){
        val job=file(id,"audiojob")
        val here=file(id,"m4a").exists()
        val remote=file(id,"m4a.remote").exists()
        if(job.exists() && job.readText()!="done"){
            label("원본 전송 대기 · 완료 후 다시 열어 주세요.",14,muted)
        }else if(remote && here) label("녹음 원본도 동기화됨",14,teal)
        else if(here || remote){
            val title=if(here)"녹음 원본도 드라이브에 저장" else "녹음 원본 내려받기"
            label(title+"   ›",15,teal,true,Color.WHITE){
                AlertDialog.Builder(this).setTitle(title)
                    .setMessage(if(here)"이 녹음만 같은 계정의 다른 폰에서 받을 수 있도록 저장합니다. 데이터 요금과 드라이브 용량을 사용할 수 있습니다." else "이 폰에 음성을 저장합니다. 모바일 데이터를 사용할 수 있습니다.")
                    .setNegativeButton("취소",null).setPositiveButton("확인"){_,_->
                        job.safeWrite(if(here)"up" else "down")
                        queue();render()
                    }.show()
            }
        } else label("원본은 녹음한 휴대폰에 있습니다.",14,muted)
    }
    private fun importMeeting(id:Long,rows:JSONArray){
        label("이 회의록을 계정으로 복사   ›",15,teal,true,Color.WHITE){
            AlertDialog.Builder(this).setTitle("기존 회의 가져오기")
                .setMessage("전체 발언과 화자 이름을 "+settings.getString("email","")+" 계정에 저장합니다. 원본 음성은 이 폰에 유지합니다.")
                .setNegativeButton("취소",null).setPositiveButton("복사"){_,_->
                    val dest=space()
                    val target=if(id==1L)1800000000001L else id
                    if(File(dest,"$target.json").exists()){toast("이미 같은 시각의 회의가 있습니다.");return@setPositiveButton}
                    runCatching{
                        val names=org.json.JSONObject()
                        for(i in 0 until rows.length()){
                            val n=rows.getJSONObject(i).getInt("id")
                            names.put(n.toString(),prefs.getString("$id-$n","화자 $n"))
                        }
                        val audio=file(id,"m4a")
                        if(audio.exists() && !File(dest,"$target.m4a").exists()){
                            val tmp=audio.copyTo(File(dest,"$id.import"),overwrite=true)
                            check(tmp.renameTo(File(dest,"$target.m4a")))
                        }
                        Journal(dest).create(target,rows,names)
                        file(id,"brief").takeIf{it.exists()}?.let{Journal(dest).add(target,"summary",it.readText())}
                        queue()
                        changedAccount()
                    }.onFailure{toast("복사 실패 · 저장 공간을 확인하세요.")}
                }.show()
        }
    }
    private fun saveBrief(id:Long,text:String){
        if(synced && id!=1L){Journal(folder).add(id,"summary",text);queue()}
        else file(id,"brief").safeWrite(text)
    }
    private fun editBrief(id:Long,rows:JSONArray){
        val input=EditText(this).apply{
            setText(file(id,"brief").takeIf{it.exists()}?.readText()?:minutes(rows))
            minLines=5;maxLines=12
        }
        AlertDialog.Builder(this).setTitle("요약 편집 · 전사와 음성은 유지됩니다").setView(input)
            .setNegativeButton("취소",null).setPositiveButton("저장"){_,_->
                val text=input.text.toString().trim()
                if(text.isNotBlank())runCatching{saveBrief(id,text);render()}.onFailure{toast("저장 공간을 확인하세요.")}
            }.show()
    }
    private fun showMeeting(id:Long) {
        label("‹   회의 목록",16,teal,true){detail=0;render()}
        label(title(id),24,ink,true)
        if(id==1L || id==1800000000001L) label("시험용 합성 음성 · 한국어 → 영어 → 한국어\n두 목소리를 번갈아 재생하는 예제입니다.",14,muted)
        val rows=runCatching{JSONArray(file(id,"json").readText())}.getOrNull()
        val cloud=if(synced && id!=1L)Journal(folder) else null
        val names=cloud?.names(id)
        fun name(n:Int)=if(names!=null) names.optString(n.toString(),"화자 $n") else prefs.getString("$id-$n","화자 $n")!!
        if(rows!=null){
            val summary=file(id,"brief")
            label("회의 요약",21,ink,true)
            label(if(summary.exists())summary.readText() else minutes(rows),16,ink,false,Color.WHITE)
            label(if(summary.exists())"저장한 요약본 · 전사 수정 후 내용을 다시 확인하세요." else "자동 발췌 초안 · 중요한 숫자와 날짜는 원본으로 확인하세요.",14,muted)
            label("요약 편집   ›",15,teal,true){editBrief(id,rows)}
            label("이 휴대폰에서 AI로 요약   ›",15,teal,true){
                AlertDialog.Builder(this).setTitle("AI 요약 초안을 만들까요?")
                    .setMessage("기존 요약은 새 초안으로 교체됩니다. 전사와 음성은 유지됩니다. 날짜와 결정 사항은 원본과 대조해 주세요.")
                    .setNegativeButton("취소",null).setPositiveButton("요약하기"){_,_->
                        startForegroundService(Intent(this,Session::class.java).setAction("summary").putExtra("retry",id).putExtra("local",local))
                        detail=0;local=false;render()
                    }.show()
            }
            if(local) importMeeting(id,rows)
        }else label("아직 요약본이 없습니다.",16,muted)
        val sound=label(if(audioOpen)"원본 음성   −" else "원본 음성   ＋",17,teal,true,Color.WHITE)
        val audioBox=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
        column.addView(audioBox,LinearLayout.LayoutParams(-1,-2))
        val root=column
        column=audioBox
        if(synced && id!=1L)audioOptions(id)
        if(file(id,"m4a").exists()) try {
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
        column=root
        audioBox.visibility=if(audioOpen) View.VISIBLE else View.GONE
        sound.setOnClickListener{
            audioOpen=!audioOpen
            if(!audioOpen){player?.pause();playButton?.text="▶   재생"}
            sound.text=if(audioOpen)"원본 음성   −" else "원본 음성   ＋"
            audioBox.visibility=if(audioOpen) View.VISIBLE else View.GONE
        }
        if(rows==null && local){label("로그아웃 후 이 회의를 다시 분석할 수 있습니다.");return}
        if(rows==null){button("회의록 다시 만들기",ink){player?.release();player=null;begin(id)};return}
        val parts=(0 until rows.length()).map{rows.getJSONObject(it)}
        if(parts.none{it.has("original")})corrected=false
        label((if(corrected)"수정한 전사" else "화자별 전사 원본")+(if(textOpen)"   −" else "   ＋"),17,teal,true,Color.WHITE){
            val y=scroll.scrollY
            textOpen=!textOpen
            render()
            scroll.post{scroll.scrollTo(0,y)}
        }
        if(id==1L && !local) label("예제 다시 분석   ›",15,teal,true){player?.release();player=null;begin(id)}
        if(!textOpen)return
        if(parts.any{it.has("original")})label(if(corrected)"전사 원본 보기" else "수정한 전사 보기",15,teal,true){
            corrected=!corrected;val y=scroll.scrollY;render();scroll.post{scroll.scrollTo(0,y)}
        }
        label("화자 이름",20,ink,true)
        for(n in parts.map{it.getInt("id")}.distinct()){
            label(name(n)+"     ·     이름 변경",16,teal,true,Color.WHITE){
                val input=EditText(this).apply{setText(name(n));setSingleLine();selectAll()}
                AlertDialog.Builder(this).setTitle("이 회의의 같은 화자 모두 변경").setView(input)
                    .setNegativeButton("취소",null).setPositiveButton("적용"){_,_->
                        val value=input.text.toString().trim().take(30).ifBlank{"화자 $n"}
                        if(cloud!=null){runCatching{cloud.add(id,"n$n",value);queue()}.onFailure{toast("저장 공간을 확인하세요.")}}
                        else prefs.edit().putString("$id-$n",value).apply()
                        render()
                    }.show()
            }
        }
        label("전체 대화",21,ink,true)
        label(if(player==null)"길게 눌러 문장 수정 · 재생은 원본 필요" else "누르면 해당 부분 재생 · 길게 누르면 문장 수정",14,muted)
        for((index,row) in parts.withIndex()){
            val sec=row.getInt("sec")
            val shown=if(corrected)row.getString("text") else row.optString("original",row.getString("text"))
            label(name(row.getInt("id"))+"   ·   "+stamp(sec)+"\n"+shown,16,ink,false,Color.WHITE){
                player?.let{if(!audioOpen)sound.performClick();it.seekTo(sec*1000);it.start();playButton?.text="Ⅱ   일시정지";scroll.smoothScrollTo(0,sound.top)}
            }.setOnLongClickListener{
                val input=EditText(this).apply{setText(row.getString("text"))}
                AlertDialog.Builder(this).setTitle("발언 수정 · 원본 음성은 유지됩니다").setView(input)
                    .setNegativeButton("취소",null).setPositiveButton("저장"){_,_->
                        val value=input.text.toString().trim()
                        if(value.isNotEmpty()) {
                            if(!row.has("original"))row.put("original",row.getString("text"))
                            corrected=true
                            row.put("text",value)
                            runCatching{
                                if(cloud!=null){cloud.add(id,"t$index",value);queue()}
                                else file(id,"json").safeWrite(rows.toString())
                            }.onFailure{toast("저장 공간을 확인하세요.")}
                            render()
                        }
                    }.show()
                true
            }
        }
    }
}
