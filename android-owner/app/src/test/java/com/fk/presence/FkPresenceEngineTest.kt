package com.fk.presence
import kotlinx.coroutines.runBlocking

private class S : PresenceStore {
    override var consent=false; override var deletePending=false; override var hadData=false
    override var boundUid:String?=null
    override var lastAttemptMs=0L; override var connections=emptySet<String>()
}
private class T : PresenceTransport {
    var online=true; var failRegister=false; var failRemove=false; var failLast=false; var user:String?=null
    var active=false; override var epoch=1L
    val calls=mutableListOf<String>()
    override val connected get()=online&&active
    override val uid get()=user
    override suspend fun open(permitNewAnonymousUser:Boolean):Boolean{calls+="open:$permitNewAnonymousUser";active=true;if(permitNewAnonymousUser && user==null)user="mockUID";return true}
    override suspend fun registerDisconnectRemoval(connection:String):Boolean{calls+="register:$connection";return !failRegister}
    override suspend fun setPresenceTimestamp(connection:String):Boolean{calls+="presence:$connection";return true}
    override suspend fun setLastSeenTimestamp():Boolean{calls+="lastSeen";return !failLast}
    override suspend fun removePresence(connection:String):Boolean{calls+="remove:$connection";return !failRemove}
    override suspend fun removeLastSeen():Boolean{calls+="removeLastSeen";return !failRemove}
    override suspend fun deleteIdentity():Boolean{calls+="deleteIdentity";user=null;return true}
    override fun purge(){calls+="purge"}
    override fun disconnect(){calls+="disconnect";active=false;epoch++}
}
fun runPresenceMockCases()=runBlocking {
    val a=S();val t=T();var foreground=true;var clock=100_000L;var seq=0
    val engine=PresenceEngine(a,t,{clock},{"connection_1234567890_${++seq}"}){foreground}
    check(engine.step()==PresenceResult.OFF && t.calls.isEmpty());println("PASS default off/no SDK call")
    a.consent=true;foreground=false;check(engine.step()==PresenceResult.OFF&&t.calls.isEmpty());foreground=true;println("PASS background gate")
    t.online=false;check(engine.step()==PresenceResult.WAITING && t.calls.none{it.startsWith("presence:")});t.online=true;println("PASS offline no timestamp")
    t.failRegister=true;check(engine.step()==PresenceResult.BACKOFF&&!t.calls.any{it.startsWith("presence:")});t.failRegister=false;println("PASS disconnect registration failure")
    check(engine.step()==PresenceResult.RECORDED);val old=a.connections.single();check(t.calls.indexOf("register:$old")<t.calls.indexOf("presence:$old"));check(t.calls.count{it=="lastSeen"}==1);println("PASS register before write/server value transport")
    clock+=45_000;check(engine.step()==PresenceResult.WAITING);check(t.calls.count{it.startsWith("presence:")}==1)
    clock+=15_000;check(engine.step()==PresenceResult.RECORDED);check(t.calls.count{it=="lastSeen"}==2);println("PASS 60-second heartbeat and throttling")
    t.epoch++;clock+=1_000;check(engine.step()==PresenceResult.RECORDED);val new=a.connections.single();check(new!=old);check(t.calls.contains("remove:$old"));check(t.calls.count{it=="lastSeen"}==2);println("PASS reconnect unique id/no lastSeen flood")
    foreground=false;engine.stop();check(a.connections.isEmpty());check(!t.active);println("PASS background remove/purge/disconnect")
    foreground=true;clock+=60_000;check(engine.step()==PresenceResult.RECORDED)
    a.consent=false;a.deletePending=true;t.online=false;check(engine.step()==PresenceResult.DELETION_PENDING&&a.deletePending&&t.user!=null)
    t.online=true;t.failRemove=true;check(engine.step()==PresenceResult.DELETION_PENDING&&a.connections.isNotEmpty()&&t.user!=null);println("PASS revoke offline/denied preserves identity and pending")
    t.failRemove=false;check(engine.step()==PresenceResult.DELETED&&!a.deletePending&&a.connections.isEmpty()&&t.user==null)
    check(t.calls.indexOfLast{it=="removeLastSeen"}<t.calls.indexOfLast{it=="deleteIdentity"});println("PASS revoke removes before deleting anonymous identity")
    val lost=S().apply{deletePending=true;hadData=true};val f=T();val le=PresenceEngine(lost,f,{clock},{"irrelevant_123456789012"}){true}
    check(le.step()==PresenceResult.DELETION_PENDING&&lost.deletePending);check(!f.calls.contains("open:true"));println("PASS lost credentials no fabricated deletion")
    val mismatch=S().apply{consent=true;boundUid="original";hadData=true};val m=T().apply{user="different"};val me=PresenceEngine(mismatch,m,{clock},{"irrelevant_123456789012"}){true}
    check(me.step()==PresenceResult.BACKOFF&&m.calls.none{it.startsWith("presence:")}&&!m.calls.contains("open:true"));println("PASS changed/lost installation identity fails closed")
}

class FkPresenceEngineTest { @org.junit.Test fun allMockRegressions() { runPresenceMockCases() } }
