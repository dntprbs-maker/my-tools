package kr.woos.minutes

import org.junit.Assert.*
import org.junit.Test

class MeetingPageTest {
    private val ids=(0L..24L).map{1797200000000L-it*86400000L}
    @Test fun pages(){
        for(n in listOf(0,1,10,11,20,25)){
            for(limit in listOf(10,20,30)){
                val page=meetingPage(ids.take(n),"",limit)
                assertEquals(n,page.count)
                assertEquals(ids.take(minOf(n,limit)),page.ids)
            }
        }
    }
    @Test fun filter(){
        val all=meetingPage(ids,"",30)
        assertEquals(2,all.months.size)
        assertEquals(ids,all.months.flatMap{meetingPage(ids,it,30).ids})
        assertEquals("",meetingPage(ids,"없는 월",10).month)
    }
}
