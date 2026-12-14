package kr.woos.minutes

import java.text.SimpleDateFormat
import java.util.*

internal data class MeetingPage(val ids:List<Long>,val count:Int,val months:List<String>,val month:String)

internal fun meetingPage(ids:List<Long>,requested:String,limit:Int):MeetingPage{
    val format=SimpleDateFormat("yyyy년 M월",Locale.KOREA)
    val byMonth=ids.groupBy{if(it==1L || it==1800000000001L)"예제" else format.format(Date(it))}
    val month=requested.takeIf{it in byMonth}.orEmpty()
    val matches=byMonth[month]?:ids
    return MeetingPage(matches.take(limit),matches.size,byMonth.keys.toList(),month)
}
