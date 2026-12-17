package kr.woos.minutes

import android.content.Context
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.view.*
import android.widget.*
import kotlin.math.hypot

internal class FloatingMic(ctx:Context,action:()->Unit):TextView(ctx){
    private val prefs=ctx.getSharedPreferences("micPosition",0)
    private val slop=ViewConfiguration.get(ctx).scaledTouchSlop
    private val margin=resources.displayMetrics.density*14
    private var dx=0f
    private var dy=0f
    private var startX=0f
    private var startY=0f
    private var dragged=false
    private val host get()=parent as View
    private val rangeX get()=(host.width-width-2*margin).coerceAtLeast(1f)
    private val rangeY get()=(host.height-height-2*margin).coerceAtLeast(1f)
    init{
        gravity=Gravity.CENTER
        setTextColor(Color.WHITE)
        textSize=14f
        val inset=(margin*.95f).toInt()
        setPadding(0,inset,0,inset)
        compoundDrawablePadding=(margin/7).toInt()
        elevation=margin/2
        setTypeface(Typeface.DEFAULT,Typeface.BOLD)
        setOnClickListener{action()}
        tooltipText="끌어서 위치 이동"
    }
    override fun onAttachedToWindow(){
        super.onAttachedToWindow()
        host.addOnLayoutChangeListener(layoutChange)
    }
    private val layoutChange=View.OnLayoutChangeListener{_,_,_,_,_,_,_,_,_->restore()}
    override fun onDetachedFromWindow(){
        (parent as? View)?.removeOnLayoutChangeListener(layoutChange)
        super.onDetachedFromWindow()
    }
    override fun onSizeChanged(w:Int,h:Int,oldw:Int,oldh:Int){
        super.onSizeChanged(w,h,oldw,oldh)
        restore()
    }
    private fun restore(){
        x=margin+rangeX*prefs.getFloat("x",1f)
        y=margin+rangeY*prefs.getFloat("y",1f)
    }
    fun display(active:Boolean){
        text=if(active)"정지" else "녹음"
        contentDescription=if(active)"녹음 종료하고 회의록 만들기" else "녹음 시작"
        val icon=if(active)GradientDrawable().apply{
            setColor(Color.WHITE)
            val size=(margin*1.4f).toInt()
            setSize(size,size);cornerRadius=margin/4
        }else context.getDrawable(R.drawable.tab_mic)!!.mutate().apply{setTint(Color.WHITE)}
        setCompoundDrawablesWithIntrinsicBounds(null,icon,null,null)
        background=GradientDrawable().apply{
            shape=GradientDrawable.OVAL
            setColor(if(active)Color.rgb(188,39,58) else Color.rgb(0,106,95))
        }
    }
    override fun onTouchEvent(e:MotionEvent):Boolean{
        when(e.actionMasked){
            MotionEvent.ACTION_DOWN->{
                dx=e.rawX;dy=e.rawY;startX=x;startY=y;dragged=false
            }
            MotionEvent.ACTION_POINTER_DOWN->dragged=true
            MotionEvent.ACTION_MOVE,MotionEvent.ACTION_UP->{
                val a=e.rawX-dx
                val b=e.rawY-dy
                if(hypot(a,b)>slop)dragged=true
                if(dragged){
                    x=(startX+a).coerceIn(margin,margin+rangeX)
                    y=(startY+b).coerceIn(margin,margin+rangeY)
                    if(e.actionMasked==MotionEvent.ACTION_UP)
                        prefs.edit().putFloat("x",(x-margin)/rangeX).putFloat("y",(y-margin)/rangeY).apply()
                }else if(e.actionMasked==MotionEvent.ACTION_UP)performClick()
            }
            MotionEvent.ACTION_CANCEL->restore()
        }
        return true
    }
}
