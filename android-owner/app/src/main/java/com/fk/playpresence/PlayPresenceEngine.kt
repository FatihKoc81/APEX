package com.fk.playpresence

enum class PlayPresenceResult { OFF, RECORDED, WAITING, DELETION_PENDING, DELETED, UNAVAILABLE }

interface PlayPresenceState {
    var consent: Boolean
    var deletePending: Boolean
    var hadData: Boolean
    var lastSeenCleared: Boolean
    var recordsCleared: Boolean
    var boundUid: String?
    var lastAttemptMs: Long
}
interface PlayPresenceTransport {
    val uid: String?
    suspend fun open(allowNewUser: Boolean): Boolean
    suspend fun claim(): Boolean
    suspend fun writeLastSeen(): Boolean
    suspend fun deleteLastSeen(): Boolean
    suspend fun deleteClaim(): Boolean
    suspend fun deleteIdentity(): Boolean
    fun stopImmediately()
}
/** Only foreground, opted-in, independently attested genuine app usage. No user/Play count claims. */
class PlayPresenceEngine(private val state: PlayPresenceState, private val transport: PlayPresenceTransport,
    private val now: () -> Long, private val foreground: () -> Boolean) {
    private fun enabled()=foreground() && state.consent && !state.deletePending
    private fun valid(uid:String)=uid.matches(Regex("[A-Za-z0-9_-]{1,128}"))
    suspend fun step():PlayPresenceResult {
        if(!foreground()) return PlayPresenceResult.OFF
        if(state.deletePending) return deleteOwn()
        if(!enabled()) return PlayPresenceResult.OFF
        val t=now()
        if(state.lastAttemptMs>0 && t>=state.lastAttemptMs && t-state.lastAttemptMs<45_000) return PlayPresenceResult.WAITING
        if(state.lastAttemptMs>0 && t<state.lastAttemptMs) return PlayPresenceResult.WAITING
        state.lastAttemptMs=t
        try {
            if(!transport.open(true) || !enabled())return PlayPresenceResult.UNAVAILABLE
            val uid=transport.uid ?: return PlayPresenceResult.UNAVAILABLE
            if(!valid(uid) || state.boundUid?.let{it!=uid}==true)return PlayPresenceResult.UNAVAILABLE
            state.boundUid=uid
            // Persist possibility of remote records before the first request; an unacknowledged PUT can still commit.
            state.hadData=true;state.lastSeenCleared=false;state.recordsCleared=false
            if(!enabled() || !transport.claim())return PlayPresenceResult.UNAVAILABLE
            if(!enabled() || !transport.writeLastSeen())return PlayPresenceResult.UNAVAILABLE
            return PlayPresenceResult.RECORDED
        }finally{transport.stopImmediately()}
    }
    suspend fun deleteOwn():PlayPresenceResult {
        if(!foreground() || !state.deletePending)return PlayPresenceResult.DELETION_PENDING
        try {
            if(!transport.open(false) || !foreground() || !state.deletePending)return PlayPresenceResult.DELETION_PENDING
            val uid=transport.uid
            if(uid==null){if(state.hadData||state.boundUid!=null)return PlayPresenceResult.DELETION_PENDING}
            else {
                if(!valid(uid) || state.boundUid?.let{it!=uid}==true)return PlayPresenceResult.DELETION_PENDING
                if(!state.recordsCleared){
                    if(!state.lastSeenCleared){
                        if(!foreground()||!transport.deleteLastSeen())return PlayPresenceResult.DELETION_PENDING
                        state.lastSeenCleared=true
                    }
                    if(!foreground()||!transport.deleteClaim())return PlayPresenceResult.DELETION_PENDING
                    state.recordsCleared=true
                }
                // Both remote deletions acknowledged; persist before deleting the Auth identity.
                state.hadData=false;state.boundUid=null
                if(!foreground()||!transport.deleteIdentity())return PlayPresenceResult.DELETION_PENDING
            }
            state.consent=false;state.deletePending=false;state.lastAttemptMs=0;state.lastSeenCleared=false;state.recordsCleared=false
            return PlayPresenceResult.DELETED
        }finally{transport.stopImmediately()}
    }
}
