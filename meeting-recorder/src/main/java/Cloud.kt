package kr.woos.minutes

import android.accounts.*
import com.google.android.gms.common.AccountPicker
import android.app.Activity
import android.content.*
import androidx.work.*
import com.google.android.gms.auth.api.identity.*
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Tasks
import java.io.File
import java.util.concurrent.TimeUnit
import java.io.IOException

internal const val ACCESS="https://www.googleapis.com/auth/drive.appdata"
internal fun requestFor(email:String)=AuthorizationRequest.builder()
    .setAccount(Account(email,"com.google"))
    .setRequestedScopes(listOf(Scope(ACCESS))).build()
internal val Context.settings get()=getSharedPreferences("drive",0)
internal val Context.accountId get()=settings.getString("owner","").orEmpty()
internal fun Context.space(owner:String=accountId):File {
    if(owner.isBlank()) return filesDir
    require(owner.matches(Regex("[a-zA-Z0-9_-]+")))
    return File(filesDir,"account-$owner").apply{mkdirs()}
}
internal fun Context.queue(periodic:Boolean=false) {
    if(accountId.isEmpty())return
    settings.edit().putString("message","동기화 대기").apply()
    val c=Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
    val wm=WorkManager.getInstance(this)
    if(periodic) wm.enqueueUniquePeriodicWork("refresh",ExistingPeriodicWorkPolicy.KEEP,
        PeriodicWorkRequest.Builder(CloudWorker::class.java,15,TimeUnit.MINUTES).setConstraints(c).build())
    wm.enqueueUniqueWork("sync",ExistingWorkPolicy.APPEND_OR_REPLACE,
        OneTimeWorkRequest.Builder(CloudWorker::class.java).setConstraints(c).build())
}
internal fun Context.logout(){
    settings.edit().clear().commit()
    val wm=WorkManager.getInstance(this)
    wm.cancelUniqueWork("sync")
    wm.cancelUniqueWork("refresh")
    CloudWorker.revision++
}
class CloudWorker(c:Context,params:WorkerParameters):Worker(c,params){
    companion object{
        @Volatile var revision=0
        private val guard=Any()
    }
    override fun doWork():Result=synchronized(guard){
        val ctx=applicationContext
        val owner=ctx.accountId
        val email=ctx.settings.getString("email",null)?:return@synchronized Result.success()
        if(owner.isEmpty()) return@synchronized Result.success()
        fun message(text:String){
            if(owner==ctx.accountId && !isStopped){
                ctx.settings.edit().putString("message",text).apply()
                revision++
            }
        }
        try{
            message("동기화 중")
            val auth=Tasks.await(Identity.getAuthorizationClient(ctx).authorize(requestFor(email)),45,TimeUnit.SECONDS)
            val token=auth.accessToken
            if(token==null){
                message("구글 계정 재연결 필요")
                return@synchronized Result.success()
            }
            val remote=Drive(token)
            check(remote.owner()==owner)
            syncFiles(ctx.space(owner),remote){check(!isStopped && ctx.accountId==owner)}
            message("동기화 완료 · "+java.text.SimpleDateFormat("MM/dd HH:mm",java.util.Locale.KOREA).format(java.util.Date()))
            Result.success()
        }catch(e:Exception){
            val reason=if(e is IOException && e.message?.matches(Regex("HTTP [0-9]{3}"))==true) e.message else ""
            message("동기화 대기 $reason · 연결과 계정 확인")
            if(runAttemptCount<4)Result.retry() else Result.success()
        }
    }
}

internal class Login(private val home:Home) {
    private val client by lazy{Identity.getAuthorizationClient(home)}
    private val store get()=home.settings
    fun pick(){
        val options=AccountPicker.AccountChooserOptions.Builder()
            .setAllowableAccountsTypes(listOf("com.google"))
            .setAlwaysShowAccountPicker(true)
            .build()
        try {
            home.startActivityForResult(AccountPicker.newChooseAccountIntent(options),310)
        } catch(e:ActivityNotFoundException){
            home.notice("Google Play 서비스를 활성화하거나 업데이트해 주세요.")
        }
    }
    private fun error(e:Exception?=null){
        val code=(e as? com.google.android.gms.common.api.ApiException)?.statusCode
        home.notice(if(code==10)"구글 로그인 등록을 확인하세요." else "연결되지 않았습니다. 계정과 인터넷 연결을 확인하세요. "+(code?:""))
    }
    fun result(code:Int,result:Int,data:Intent?){
        if(result!=Activity.RESULT_OK || data==null){home.notice("연결을 취소했습니다.");return}
        if(code==310){
            val email=data.getStringExtra(AccountManager.KEY_ACCOUNT_NAME)?:return error()
            store.edit().putString("pending",email).commit()
            client.authorize(requestFor(email)).addOnSuccessListener(home){a->
                if(a.hasResolution()){
                    try{home.startIntentSenderForResult(a.pendingIntent!!.intentSender,311,null,0,0,0)}
                    catch(e:Exception){error(e)}
                }else complete(a)
            }.addOnFailureListener(home){error(it)}
        }else try{complete(client.getAuthorizationResultFromIntent(data))}catch(e:Exception){error(e)}
    }
    private fun complete(auth:AuthorizationResult){
        val email=store.getString("pending",null)?:return error()
        val token=auth.accessToken?:return error()
        Thread{
            val identity=runCatching{Drive(token).owner()}.getOrNull()
            home.runOnUiThread{
                if(home.isDestroyed || home.isFinishing)return@runOnUiThread
                if(identity.isNullOrBlank() || Session.active!=0L || email!=store.getString("pending",null))error()
                else {
                    store.edit().clear().putString("owner",identity).putString("email",email).putString("message","동기화 대기").commit()
                    home.queue(true)
                    home.changedAccount()
                }
            }
        }.start()
    }
}
