package com.apex.app
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class BargeIn702Test{
    private fun run(d:BargeInDetector702,frames:Int,level:(Int)->Double):Int?{repeat(frames){if(d.feed(level(it),20))return it};return null}
    private fun echo(peak:Double,seed:Int):(Int)->Double{val r=Random(seed);return{i->if(i%70>58)4.0 else peak*(.35+.65*r.nextDouble())}}
    @Test fun ownAnswerNeverStopsItself(){for(seed in 1..20){assertNull(run(BargeInDetector702(true),6000,echo(45.0,seed)));assertNull(run(BargeInDetector702(false),6000,echo(1500.0,seed)))}}
    @Test fun ownerIsHeardWithinHalfASecond(){
        for(seed in 1..20){
            val quiet=BargeInDetector702(true);assertNull(run(quiet,400,echo(45.0,seed)));assertTrue(checkNotNull(run(quiet,60){300.0})<=25)
            val loud=BargeInDetector702(false);assertNull(run(loud,400,echo(500.0,seed)));assertTrue(checkNotNull(run(loud,60){1900.0})<=25)
        }
    }
    @Test fun shortKnockAndSilenceDoNothing(){val d=BargeInDetector702(true);assertNull(run(d,300){2.0});assertNull(run(d,8){900.0});assertNull(run(d,300){2.0})}
    @Test fun lateAnswerStartIsLearnedNotTakenForTheOwner(){val d=BargeInDetector702(false);assertNull(run(d,30){3.0});assertNull(run(d,400,echo(1500.0,3)))}
}
