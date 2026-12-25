package com.apex.app

import org.json.JSONObject

// Only the dedicated Negan host may advertise connections. Never accept or display a key.
internal data class OwnerProviderConnection(val id:String,val status:String) {
    fun title() = if(id=="kimi") "Kimi · yönetici uzmanı" else "Codex · analiz uzmanı"
    fun description() = when(status) {
        "missing_key" -> "Bağlı değil — ayrı Test anahtarı gerekli."
        "approval_required" -> "Kullanım ve sağlayıcı sınırı onayı gerekli."
        "budget_required" -> "Ortak aylık bütçe doğrulanmadı; ücretli çağrı kapalı."
        "ready" -> "Hazır — görev başında ayrıca ücret onayı alınır."
        "provider_unavailable" -> "Sağlayıcı henüz kullanıma hazır değil."
        else -> "Bağlantı doğrulanamadı."
    }
}
internal fun parseOwnerProviderConnections(config:JSONObject):List<OwnerProviderConnection> {
    if(config.optString("manager")!="Negan") return emptyList()
    val rows=config.optJSONArray("connections")?:return emptyList()
    if(rows.length()!=2) return emptyList()
    val allowed=setOf("missing_key","approval_required","budget_required","ready","provider_unavailable")
    val result=(0 until rows.length()).mapNotNull { i ->
        val j=rows.optJSONObject(i)?:return@mapNotNull null
        val id=j.optString("id");val status=j.optString("status")
        if(id in setOf("kimi","codex")&&status in allowed) OwnerProviderConnection(id,status) else null
    }
    return result.takeIf{it.map{row->row.id}.toSet()==setOf("kimi","codex")&&it.size==2}?:emptyList()
}
