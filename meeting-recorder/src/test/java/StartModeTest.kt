package kr.woos.minutes

import org.junit.Assert.*
import org.junit.Test

class StartModeTest {
    @Test fun firstLaunchAndCancelledLogin(){assertTrue(needsChoice("",false,0))}
    @Test fun rememberLocalMode(){assertFalse(needsChoice("",true,0))}
    @Test fun rememberSignedInAccount(){assertFalse(needsChoice("saved-owner",false,0))}
    @Test fun recordingTakesPriority(){assertFalse(needsChoice("",false,42))}
}
