package dev.phoneagent.lab

import org.junit.Assert.*
import org.junit.Test

class MopWatchTest {
    @Test fun rinseAlertRepeatsOnceAfterTwoMinutesAndResetsOnResume() {
        val r=RinseReminder()
        assertFalse(r.shouldNotify(false,0))
        assertTrue(r.shouldNotify(true,100))
        assertFalse(r.shouldNotify(true,120099))
        assertTrue(r.shouldNotify(true,120100))
        assertFalse(r.shouldNotify(true,250000))
        assertFalse(r.shouldNotify(false,300000))
        assertTrue(r.shouldNotify(true,400000))
    }
    private val run=ClothSession(20,202,100L)
    private fun status(area:Double,state:Int=18)=Snapshot(state,85,0,102,emptyList(),200L,
        MopStatus(true,true,202),100,area,3)

    @Test fun onlyPauseOnceAndCountAgainFromConfirmedResume() {
        assertEquals(ClothStep.TRACK,run.check(status(19.99)))
        assertEquals(ClothStep.PAUSE,run.check(status(20.1)))
        val stopped=run.advance(status(20.2,10))!!
        assertTrue(stopped.due)
        assertEquals(ClothStep.WAIT,stopped.check(status(20.2,10).copy(mop=MopStatus())))
        val resumed=stopped.advance(status(20.3))!!
        assertFalse(resumed.due)
        assertEquals(20.3,resumed.baseline,0.001)
        assertEquals(ClothStep.TRACK,resumed.check(status(40.0)))
        assertEquals(ClothStep.PAUSE,resumed.check(status(40.4)))
    }
    @Test fun manualPauseDoesNotResetInterval() {
        val stopped=run.advance(status(12.0,10))!!
        assertFalse(stopped.due)
        assertEquals(ClothStep.PAUSE,stopped.check(status(20.0)))
        assertEquals(ClothStep.WAIT,run.check(status(10.0,3)))
    }
    @Test fun doNotPauseDryNewFinishedOrFaultedRuns() {
        val active=run.advance(status(12.0))!!
        listOf(status(33.0,8),status(23.0,6),status(0.0),status(22.0).copy(error=1),
            status(30.0).copy(seconds=0),status(20.0).copy(mop=MopStatus(true,true,200)),
            status(23.0).copy(at=11000000L),status(20.0).copy(mop=MopStatus(true,false,202))
        ).forEach { assertNull(active.advance(it)) }
    }
}
