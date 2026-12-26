package com.apex.app

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject

internal data class OwnerProviderReadiness(val id:String,val title:String,val model:String,val status:String,val setup:String,val free:Boolean)
private val readinessIds=setOf("kimi","openai","deepseek_v41","amazon_ergo","muse_ember","openrouter_free","codex","antigravity")
internal fun parseOwnerProviderReadiness(j:JSONObject):List<OwnerProviderReadiness>{
    val a=j.getJSONArray("readiness");require(a.length()==readinessIds.size);val seen=mutableSetOf<String>()
    return (0 until a.length()).map{i->val r=a.getJSONObject(i);val id=r.getString("id");require(id in readinessIds&&seen.add(id))
        OwnerProviderReadiness(id,r.getString("title").take(100),r.getString("model").take(150),r.getString("status").take(50),r.getString("setup").take(600),r.optBoolean("free"))}
}
internal fun ownerOpenRouterOAuthUri(raw:String):Uri {
    val u=Uri.parse(raw);require(u.scheme=="https"&&u.host=="openrouter.ai"&&u.port in setOf(-1,443)&&u.path=="/auth"&&u.userInfo.isNullOrEmpty())
    require(u.getQueryParameter("callback_url")=="https://apex-owner-test-isolated.fatihkoc7.workers.dev/owner-test/providers/openrouter/callback")
    require(u.getQueryParameter("code_challenge_method")=="S256"&&u.getQueryParameter("state").orEmpty().matches(Regex("[A-Za-z0-9_-]{43}"))&&u.getQueryParameter("code_challenge").orEmpty().matches(Regex("[A-Za-z0-9_-]{43}")))
    require(u.getQueryParameter("limit")=="0.01"&&u.getQueryParameter("expiration")=="30-days")
    require(u.queryParameterNames==setOf("callback_url","state","code_challenge","code_challenge_method","limit","expiration","key_label"))
    return u
}
internal fun ownerOpenRouterManageUri(raw:String):Uri {
    val u=Uri.parse(raw);require(u.scheme=="https"&&u.host=="openrouter.ai"&&u.port in setOf(-1,443)&&u.userInfo.isNullOrEmpty()&&u.path.orEmpty().matches(Regex("/keys/[a-f0-9]{64}"))&&u.query.isNullOrEmpty()&&u.fragment.isNullOrEmpty())
    return u
}
private val officialOnboarding=mapOf(
    "kimi" to "https://platform.kimi.ai/console/projects/api-keys",
    "openai" to "https://platform.openai.com/api-keys",
    "deepseek_v41" to "https://platform.deepseek.com/api_keys",
    "amazon_ergo" to "https://openrouter.ai/settings/keys",
    "muse_ember" to "https://openrouter.ai/collections/free-models",
    "codex" to "https://platform.openai.com/api-keys",
    "antigravity" to "https://antigravity.google/docs/install/?tab=cli"
)
