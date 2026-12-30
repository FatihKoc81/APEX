package com.apex.app
import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.fk.presence.FkPresenceAndroid
import com.google.firebase.FirebaseApp
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
@RunWith(AndroidJUnit4::class)
class FkPresenceOfflineInstrumentedTest {
 @Test fun configuredConsentOffNeverStartsNamedFirebaseEvenOnResume() {
  val inst=InstrumentationRegistry.getInstrumentation();val ctx=inst.targetContext
  assertEquals("com.fatihkoc.apexassistant.test",ctx.packageName)
  assertTrue(ctx.assets.list("")!!.contains("fk-presence-test.json"))
  val a=inst.startActivitySync(Intent(ctx,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
  try {
   inst.runOnMainSync{FkPresenceAndroid.install(a,"apex");FkPresenceAndroid.foreground(true)}
   assertTrue(FkPresenceAndroid.available());assertFalse(ctx.getSharedPreferences("fk_presence_v1",0).getBoolean("consent",false));assertFalse(FirebaseApp.getApps(ctx).any{it.name=="fkPresence"})
   inst.runOnMainSync{FkPresenceAndroid.foreground(false);FkPresenceAndroid.foreground(true)}
   assertFalse(FirebaseApp.getApps(ctx).any{it.name=="fkPresence"})
  } finally {inst.runOnMainSync{a.finish()}}
 }
}
