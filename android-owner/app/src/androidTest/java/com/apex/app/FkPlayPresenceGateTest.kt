package com.apex.app
import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.fk.playpresence.FkPlayPresence
import com.google.firebase.FirebaseApp
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
@RunWith(AndroidJUnit4::class)
class FkPlayPresenceGateTest {
 @Test fun configuredSideloadNeverStartsProductionMeasurement() {
  val inst=InstrumentationRegistry.getInstrumentation();val ctx=inst.targetContext
  assertEquals("com.fatihkoc.apexassistant",ctx.packageName)
  assertTrue(ctx.assets.list("")!!.contains("fk-play-presence.json"))
  val a=inst.startActivitySync(Intent(ctx,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
  try {
   inst.runOnMainSync { FkPlayPresence.install(a,"apex","com.fatihkoc.apexassistant");FkPlayPresence.foreground(true) }
   assertFalse(FkPlayPresence.available());assertFalse(FirebaseApp.getApps(ctx).any{it.name=="FkPlayPresence"})
   assertFalse(ctx.getSharedPreferences("fk_play_presence_v1",0).getBoolean("consent",false))
  } finally { inst.runOnMainSync { a.finish() } }
 }
}
