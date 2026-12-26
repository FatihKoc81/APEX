package com.apex.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.*

/** Owner-only local consent; never stores credentials or captured speech. */
internal object OwnerVoiceConsent648 {
    private fun marker(c:Context,s:OwnerTestSession):String? {
        if(c.packageName!="com.fatihkoc.apexassistant.test"||!s.usable())return null
        return OwnerTestBuild.SUBJECT_MARKER.takeIf{it.matches(Regex("[a-f0-9]{64}"))}?:OwnerRoutingMarkerStore.load(c)
    }
    internal fun subject(c:Context,s:OwnerTestSession)=marker(c,s)
    private fun prefs(c:Context)=c.getSharedPreferences("apex_owner_voice_choices_648",Context.MODE_PRIVATE)
    private fun key(c:Context,s:OwnerTestSession,choice:String)=marker(c,s)?.let{"$choice:$it"}
    fun dictationAllowed(c:Context,s:OwnerTestSession)=key(c,s,"dictation")?.let{prefs(c).getBoolean(it,false)}==true
    fun allowDictation(c:Context,s:OwnerTestSession)=key(c,s,"dictation")?.let{prefs(c).edit().putBoolean(it,true).commit()}==true
    fun revokeDictation(c:Context,s:OwnerTestSession){key(c,s,"dictation")?.let{prefs(c).edit().remove(it).commit()}}
    fun sampleAllowed(c:Context,s:OwnerTestSession)=key(c,s,"sample")?.let{prefs(c).getBoolean(it,false)}==true
    fun allowSample(c:Context,s:OwnerTestSession)=key(c,s,"sample")?.let{prefs(c).edit().putBoolean(it,true).commit()}==true
    fun revokeSample(c:Context,s:OwnerTestSession){key(c,s,"sample")?.let{prefs(c).edit().remove(it).commit()}}
    fun markRequested(c:Context)=prefs(c).edit().putBoolean("mic_requested",true).commit()
    fun requested(c:Context)=prefs(c).getBoolean("mic_requested",false)
}
internal enum class MicAction648 { START, REQUEST, SETTINGS }
internal fun micAction648(granted:Boolean,previouslyAsked:Boolean,rationale:Boolean):MicAction648 =
    if(granted)MicAction648.START else if(previouslyAsked&&!rationale)MicAction648.SETTINGS else MicAction648.REQUEST

internal fun micAction648(activity:ComponentActivity)=micAction648(
    activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED,
    OwnerVoiceConsent648.requested(activity),
    activity.shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO))
internal fun openMicSettings648(activity:ComponentActivity)=runCatching {
    activity.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+activity.packageName)))
}.isSuccess

/** One terminal result per explicitly started turn; late jobs and duplicate callbacks cannot send. */
internal class VoiceTurn648 {
    private var generation=0L;private var active=false
    fun start():Long? {if(active)return null;active=true;generation++;return generation}
    fun current(id:Long)=active&&generation==id
    fun cancel(){generation++;active=false}
    fun complete(id:Long,text:String):String? {if(!current(id))return null;active=false;return text.trim().take(4000).takeIf{it.isNotBlank()}}
}

/** Owner dictation uses the already bundled pinned Turkish speech model, not an
 * unsupported Android RecognitionService. No audio leaves memory or the device. */
@Composable internal fun OwnerOfflineDictation648Dialog(activity:ComponentActivity,session:OwnerTestSession,onClose:()->Unit,onSubmit:(String)->Unit){
    val scope=rememberCoroutineScope();val gate=remember{VoiceTurn648()}
    var detail by remember{mutableStateOf("Mikrofon hazırlanıyor…")}
    var capture by remember{mutableStateOf<VoiceCapture623?>(null)};var job by remember{mutableStateOf<Job?>(null)}
    var processing by remember{mutableStateOf(false)};var failed by remember{mutableStateOf(false)}
    var pendingPermission by remember{mutableStateOf(false)};var closed by remember{mutableStateOf(false)}
    var settingsNeeded by remember{mutableStateOf(false)};var level by remember{mutableStateOf(0f)}
    val closeLatest by rememberUpdatedState(onClose);val submitLatest by rememberUpdatedState(onSubmit)
    fun stop(){gate.cancel();capture?.close();job?.cancel();capture=null;processing=false;level=0f}
    fun cancel(){if(closed)return;closed=true;stop();closeLatest()}
    fun fail(msg:String){if(!closed){detail=msg;failed=true;processing=false;level=0f}}
    fun start(){
        if(closed||job!=null||pendingPermission||!session.usable())return
        if(!activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)){fail("Uygulamaya dönüp yeniden dene.");return}
        val ticket=gate.start()?:return
        failed=false;processing=false;settingsNeeded=false;level=0f;detail="Dinliyorum…"
        val rec=VoiceCapture623(activity,brief=true,maxSamples=960000,maxDurationMs=68000){value->
            activity.runOnUiThread{if(gate.current(ticket)&&!processing)level=value}
        };capture=rec
        job=scope.launch{
            try{
                val pcm=withContext(Dispatchers.IO){rec.capture()}
                if(!gate.current(ticket)||closed){pcm?.fill(0);return@launch}
                if(pcm==null||pcm.isEmpty()){pcm?.fill(0);gate.complete(ticket,"");fail("Konuşma algılanmadı. Tekrar konuşabilirsin.");return@launch}
                processing=true;level=0f;detail="Türkçe konuşman cihazda çözümleniyor…"
                val text=try{withContext(Dispatchers.IO){TurkishOffline623.transcribe(activity,pcm)}}finally{pcm.fill(0)}
                val value=gate.complete(ticket,text)
                if(value!=null&&!closed&&session.usable()&&activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)){closed=true;closeLatest();submitLatest(value)}
                else if(!closed)fail("Türkçe konuşma çözümlenemedi; mesaj gönderilmedi.")
            }catch(e:CancellationException){throw e}catch(_:Throwable){gate.cancel();fail("Cihazdaki Türkçe ses tanıma başlatılamadı. Mesaj gönderilmedi.")}
            finally{rec.close();if(capture===rec){capture=null;processing=false;level=0f};job=null}
        }
    }
    val permission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){ok->
        pendingPermission=false
        if(!closed){if(ok)start()else{settingsNeeded=micAction648(activity)==MicAction648.SETTINGS;fail(if(settingsNeeded)"Mikrofon kapalı. Android ayarlarından izin ver."else"Mikrofon izni verilmedi; tekrar denemek için dokun.")}}
    }
    fun ask(){
        if(closed||pendingPermission||job!=null)return
        failed=false
        when(micAction648(activity)){
            MicAction648.START->start()
            MicAction648.REQUEST->{pendingPermission=true;settingsNeeded=false;OwnerVoiceConsent648.markRequested(activity);runCatching{permission.launch(Manifest.permission.RECORD_AUDIO)}.onFailure{pendingPermission=false;fail("Mikrofon izni açılamadı.")}}
            MicAction648.SETTINGS->{settingsNeeded=true;fail("Mikrofon kapalı. Android ayarlarından izin ver.")}
        }
    }
    LaunchedEffect(Unit){ask()}
    DisposableEffect(session.identityKey){val observer=LifecycleEventObserver{_,e->
        if(e==Lifecycle.Event.ON_STOP&&!pendingPermission)cancel()
    };activity.lifecycle.addObserver(observer);onDispose{closed=true;stop();activity.lifecycle.removeObserver(observer)}}
    Dictation627Panel(detail,"",level,job!=null&&!processing,processing,failed&&job==null,false,{cancel()},{
        if(capture!=null&&!processing){processing=true;level=0f;detail="Sözlerin çözümleniyor…";capture?.finish()}
    },{if(settingsNeeded){cancel();openMicSettings648(activity)}else ask()},retryLabel=if(settingsNeeded)"Mikrofon ayarları"else"Tekrar konuş")
}
