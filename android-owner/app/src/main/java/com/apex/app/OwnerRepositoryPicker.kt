package com.apex.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import org.json.JSONObject

internal fun ownerRepoName(name:String)=name.matches(Regex("(?i)FatihKoc81/[A-Za-z0-9._-]{1,90}"))
internal fun ownerRepoBranch(branch:String)=branch.length in 1..150 &&
    branch.matches(Regex("[A-Za-z0-9._/-]+"))&&!branch.contains("..")&&!branch.contains("//")&&
    branch.split('/').all{it.isNotBlank()&&!it.startsWith(".")&&!it.endsWith(".lock")}
internal data class OwnerRepository(val fullName:String,val defaultBranch:String,val isPrivate:Boolean,val canWrite:Boolean?=null,val branchAccess:Boolean?=null)
internal data class OwnerRepositoryTarget(val repository:OwnerRepository,val branch:String?=null) {
    val name get()=repository.fullName
}
internal fun parseOwnerRepoCatalog(j:JSONObject):List<OwnerRepository>{
    val rows=j.getJSONArray("repositories")
    require(rows.length()<=1000)
    return (0 until rows.length()).mapNotNull{i->
        val r=rows.optJSONObject(i)?:return@mapNotNull null
        val name=r.optString("fullName");val branch=r.optString("defaultBranch")
        if(ownerRepoName(name)&&ownerRepoBranch(branch))OwnerRepository(name,branch,r.optBoolean("private"),r.optBoolean("canWrite").takeIf{r.has("canWrite")},r.optBoolean("branchAccess").takeIf{r.has("branchAccess")})else null
    }.distinctBy{it.fullName.lowercase()}
}
internal suspend fun OwnerTestApi.ownerRepoCatalog(session:OwnerTestSession)=parseOwnerRepoCatalog(call("GET","/owner-test/repositories",session))
internal suspend fun OwnerTestApi.ownerRepoBranches(session:OwnerTestSession,repo:OwnerRepository):List<String>{
    require(ownerRepoName(repo.fullName));val j=call("GET","/owner-test/repositories/"+repo.fullName.substringAfter('/')+"/branches",session)
    val rows=j.getJSONArray("branches");require(rows.length()<=1000)
    return (0 until rows.length()).map{rows.optString(it)}.filter(::ownerRepoBranch).distinct()
}
@Composable internal fun OwnerRepositoryPicker(api:OwnerTestApi,session:OwnerTestSession,onClose:()->Unit,onChoose:(OwnerRepositoryTarget?)->Unit){
    var error by remember{mutableStateOf<String?>(null)}
    var catalog by remember{mutableStateOf<List<OwnerRepository>?>(null)}
    var selected by remember{mutableStateOf<OwnerRepository?>(null)}
    var branches by remember{mutableStateOf<List<String>?>(null)}
    var query by remember{mutableStateOf("")}
    var refresh by remember{mutableIntStateOf(0)}
    fun normalize(s:String)=s.lowercase(java.util.Locale("tr")).replace('ı','i')
    LaunchedEffect(refresh){
        error=null;catalog=null
        try{catalog=api.ownerRepoCatalog(session)}catch(e:CancellationException){throw e}catch(_:Exception){error="GitHub depo envanteri alınamadı. Yetkili Test bağlantısı veya sunucu sürümü gerekiyor."}
    }
    LaunchedEffect(selected){
        branches=null;query=""
        selected?.let{repo->if(repo.branchAccess==false){branches=emptyList();error="Bu depo yalnız metadata erişimine açık; dal ve kaynak içeriği paylaşılmaz.";return@let};try{branches=api.ownerRepoBranches(session,repo)}catch(e:CancellationException){throw e}catch(_:Exception){error="Dallar doğrulanamadı. Yalnız depo seçebilir veya yeniden deneyebilirsin."}}
    }
    AlertDialog(onDismissRequest=onClose,title={Text(if(selected==null)"GitHub çalışma alanı"else selected!!.fullName.substringAfter('/'))},text={
        Column(Modifier.fillMaxWidth().heightIn(max=460.dp)){
            Text("Kod emirleri yalnız yetkili kaynak depolarında ve ayrı aday görev dalında yürür. Sadece metadata erişimi olan depolarda dal veya kod açılmaz.")
            OutlinedTextField(query,{query=it.take(80)},label={Text(if(selected==null)"Depo ara"else"Dalda ara")},singleLine=true,modifier=Modifier.fillMaxWidth())
            error?.let{Text(it,color=MaterialTheme.colorScheme.error)}
            if(selected==null){
                val rows=catalog
                if(rows==null&&error==null)LinearProgressIndicator(Modifier.fillMaxWidth())
                if(rows!=null)LazyColumn(Modifier.heightIn(max=320.dp)){items(rows.filter{normalize(it.fullName).contains(normalize(query))},key={it.fullName}){repo->
                    TextButton(onClick={selected=repo;error=null},modifier=Modifier.fillMaxWidth()){Text(repo.fullName+(if(repo.isPrivate)" · özel"else"")+(if(repo.branchAccess==false)" · metadata"else if(repo.canWrite==false)" · yazma doğrulanmadı"else""))}
                }}
                if(error!=null)TextButton(onClick={refresh++}){Text("Yenile")}
            }else{
                val r=selected!!
                TextButton(enabled=r.canWrite!=false&&r.branchAccess!=false,onClick={onChoose(OwnerRepositoryTarget(r))}){Text("Depoyu seç · "+r.defaultBranch+" (varsayılan kaynak)")}
                if(branches==null&&error==null)LinearProgressIndicator(Modifier.fillMaxWidth())
                LazyColumn(Modifier.heightIn(max=280.dp)){items(branches.orEmpty().filter{normalize(it).contains(normalize(query))},key={it}){branch->
                    TextButton(enabled=r.canWrite!=false&&r.branchAccess!=false,onClick={onChoose(OwnerRepositoryTarget(r,branch))},modifier=Modifier.fillMaxWidth()){Text(branch+" · ayrı görev dalı aç")}
                }}
                TextButton(onClick={selected=null;error=null}){Text("Depolara dön")}
            }
        }
    },confirmButton={TextButton(onClick=onClose){Text("Kapat")}},dismissButton={TextButton(onClick={onChoose(null)}){Text("Seçimi kaldır")}})
}
