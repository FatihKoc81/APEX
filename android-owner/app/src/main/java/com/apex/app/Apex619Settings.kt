package com.apex.app
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.util.Locale

private val S619Background=Color(0xFF101010)
private val S619Card=Color(0xFF222222)
private val S619Line=Color(0xFF353535)
private val S619Text=Color(0xFFF6F6F6)
private val S619Muted=Color(0xFFAAAAAA)
private data class S619Row(val title:String,val detail:String,val icon:ImageVector,val click:()->Unit)
@Composable internal fun Apex619Settings(displayName:String?,accountSubtitle:String,versionLabel:String,onClose:()->Unit,onSwitchAccount:()->Unit,onCustomize:()->Unit,onModels:()->Unit,onPrivacy:()->Unit,onSecurity:()->Unit,onUpdates:()->Unit,onVoice:()->Unit,onVoiceProfile:(()->Unit)?=null,ownerTasksTitle:String="Görevler · Kimi yönetici",onOwnerTasks:(()->Unit)?=null,onGithubWorkspace:(()->Unit)?=null,onPairDevice:(()->Unit)?=null,onPairPlay:(()->Unit)?=null){
 val context=LocalContext.current;var query by remember{mutableStateOf("")};var info by remember{mutableStateOf<Pair<String,String>?>(null)};var switchConfirm by remember{mutableStateOf(false)}
 val name=formatProfileDisplayName(displayName)?:"Google hesabı"
 val initials=profileInitials(displayName)
 val details=listOf(
 listOf(S619Row("Hesap değiştir","Başka bir Google hesabıyla giriş",Icons.Default.SwapHoriz){switchConfirm=true},S619Row("APEX'i özelleştir","Sana nasıl hitap edilsin?",Icons.Default.Edit){onCustomize()}) + listOfNotNull(onVoiceProfile?.let{callback->S619Row("Sesim","Özel ses örneği, ses doğrulaması ve kayıtlar",Icons.Default.Mic){callback()}}),
 listOf(S619Row("Genel","Uygulama ve sürüm",Icons.Default.Settings){info="Genel" to "APEX sürümü: $versionLabel. Kişisel ve standart hesap erişimi ayrıdır."},S619Row("Yapay zekâ bağlantıları","Modeller ve bağlantı durumu",Icons.Default.Tune){onModels()},if(onOwnerTasks!=null)S619Row("Harcama sınırı","Bütün modeller için ortak · aç, durdur, artır",Icons.Default.Info){onModels()}else S619Row("Kullanım ve limitler","Model sağlayıcısının bilgileri",Icons.Default.Info){info="Kullanım ve limitler" to "Kredi yalnız doğrulanmış sağlayıcı bakiyesi veya anahtar limiti varsa gösterilir. Bilinmeyen kredi sınırsız kullanım değildir. Ücretli model isteği için onay gerekir."},S619Row("Bildirimler","Android bildirim ayarları",Icons.Default.Notifications){runCatching{context.startActivity(Intent(if(Build.VERSION.SDK_INT>=26)Settings.ACTION_APP_NOTIFICATION_SETTINGS else Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply{if(Build.VERSION.SDK_INT>=26)putExtra(Settings.EXTRA_APP_PACKAGE,context.packageName)else data=Uri.parse("package:"+context.packageName)})}.onFailure{info="Bildirimler" to "Android ayarları açılamadı."}},S619Row("Sesli iletişim","Konuşma ve mikrofon",Icons.Default.Mic){onVoice()}),
 listOf(S619Row("Korumalar","Hesap ve konuşma güvenliği",Icons.Default.Lock){info="Korumalar" to "Oturum hesabına bağlıdır. Haricî sağlayıcıların veri işleme ve saklama kuralları ayrıca geçerlidir."},S619Row("Hesap güvenliği ve giriş","Oturum ve hesabı yönet",Icons.Default.Security){onSecurity()},S619Row("Veri kontrolleri","Gizlilik ve hesap verileri",Icons.Default.Lock){onPrivacy()},S619Row("Güncellemeleri denetle",versionLabel,Icons.Default.Refresh){onUpdates()}) + listOfNotNull(if(com.fk.playpresence.FkPlayPresence.available()) S619Row("Anonim kullanım ölçümü","İsteğe bağlı · Varsayılan kapalı",Icons.Default.Info){(context as? android.app.Activity)?.let{com.fk.playpresence.FkPlayPresence.showConsent(it)}} else null),
 listOfNotNull(
  onOwnerTasks?.let{callback->S619Row(ownerTasksTitle,"Görevleri ve emirleri takip et",Icons.Default.List){callback()}},
  onGithubWorkspace?.let{callback->S619Row("GitHub çalışma alanı","Depolar ve dallar",Icons.Default.Tune){callback()}},
  onPairDevice?.let{callback->S619Row("APEX Test cihazını eşleştir","Negan Test · mevcut verileri silmeden eşleştir",Icons.Default.Security){callback()}},
  onPairPlay?.let{callback->S619Row("APEX Play hesabını eşleştir","Yalnız kendi Play hesabına açık onay",Icons.Default.Security){callback()}}
 ))
 fun matches(row:S619Row):Boolean{val q=query.trim().lowercase(Locale.forLanguageTag("tr"));return q.isEmpty()||(row.title+" "+row.detail).lowercase(Locale.forLanguageTag("tr")).contains(q)}
 val filtered=details.map{it.filter(::matches)}.filter{it.isNotEmpty()}
 Dialog(onDismissRequest=onClose,properties=DialogProperties(usePlatformDefaultWidth=false,decorFitsSystemWindows=false)){Surface(color=S619Background,contentColor=S619Text,modifier=Modifier.fillMaxSize()){Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()){
 Row(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=10.dp),verticalAlignment=Alignment.CenterVertically){S619Circle(Icons.Default.ArrowBack,"Geri",onClose);Text("Ayarlar",Modifier.weight(1f),fontSize=22.sp,fontWeight=FontWeight.SemiBold,textAlign=TextAlign.Center);S619Circle(Icons.Default.Info,"Ayarlar hakkında"){info="APEX" to "APEX · $versionLabel"}}
 LazyColumn(Modifier.weight(1f).fillMaxWidth(),contentPadding=PaddingValues(horizontal=16.dp,vertical=8.dp),verticalArrangement=Arrangement.spacedBy(16.dp)){
 if(query.isBlank())item{Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(S619Card).clickable(onClick=onSecurity).padding(16.dp),verticalAlignment=Alignment.CenterVertically){Box(Modifier.size(48.dp).clip(CircleShape).background(Color(0xFF1FA463)),contentAlignment=Alignment.Center){if(initials.isBlank())Icon(Icons.Outlined.Person,null,tint=Color.White,modifier=Modifier.size(25.dp))else Text(initials,color=Color.White,fontWeight=FontWeight.SemiBold,fontSize=18.sp)};Spacer(Modifier.width(14.dp));Column(Modifier.weight(1f)){Text(name,fontSize=17.sp,fontWeight=FontWeight.SemiBold,maxLines=1,overflow=TextOverflow.Ellipsis);Text(accountSubtitle,color=S619Muted,fontSize=13.sp,maxLines=2)};Icon(Icons.Default.KeyboardArrowRight,"Hesap",tint=S619Muted)}}
 filtered.forEach{rows->item{Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(S619Card)){rows.forEachIndexed{i,row->Row(Modifier.fillMaxWidth().clickable(onClick=row.click).padding(horizontal=15.dp,vertical=14.dp),verticalAlignment=Alignment.CenterVertically){Icon(row.icon,null,tint=S619Text,modifier=Modifier.size(23.dp));Spacer(Modifier.width(14.dp));Column(Modifier.weight(1f)){Text(row.title,fontSize=16.sp,color=S619Text,fontWeight=FontWeight.Medium);Text(row.detail,fontSize=12.sp,color=S619Muted,maxLines=1,overflow=TextOverflow.Ellipsis)};Icon(Icons.Default.KeyboardArrowRight,null,tint=S619Muted,modifier=Modifier.size(21.dp))};if(i<rows.lastIndex)HorizontalDivider(Modifier.padding(start=52.dp),color=S619Line)}}}}
 if(filtered.isEmpty())item{Text("Eşleşen ayar bulunamadı.",Modifier.padding(16.dp),color=S619Muted)}}
 OutlinedTextField(value=query,onValueChange={query=it},modifier=Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=12.dp),singleLine=true,shape=RoundedCornerShape(28.dp),placeholder={Text("Ayar ara",color=S619Muted)},leadingIcon={Icon(Icons.Default.Search,null,tint=S619Muted)},trailingIcon={if(query.isNotBlank())IconButton(onClick={query=""}){Icon(Icons.Default.Close,"Temizle")}},colors=OutlinedTextFieldDefaults.colors(focusedContainerColor=S619Card,unfocusedContainerColor=S619Card,focusedBorderColor=S619Line,unfocusedBorderColor=Color.Transparent,focusedTextColor=S619Text,unfocusedTextColor=S619Text))
 }}}
 info?.let{(title,body)->AlertDialog(onDismissRequest={info=null},title={Text(title)},text={Text(body)},confirmButton={TextButton(onClick={info=null}){Text("Tamam")}})}
 if(switchConfirm)AlertDialog(onDismissRequest={switchConfirm=false},title={Text("Hesap değiştirilsin mi?")},text={Text("Bu cihazdaki mevcut oturum kapanır. Sonra Google hesabını yeniden seçebilirsin. Bağlı hesap ayarları silinmez.")},confirmButton={TextButton(onClick={switchConfirm=false;onSwitchAccount()}){Text("Hesap değiştir")}},dismissButton={TextButton(onClick={switchConfirm=false}){Text("Vazgeç")}})
}
@Composable private fun S619Circle(icon:ImageVector,label:String,onClick:()->Unit){Surface(onClick=onClick,shape=CircleShape,color=S619Card,modifier=Modifier.size(42.dp)){Box(contentAlignment=Alignment.Center){Icon(icon,label,tint=S619Text,modifier=Modifier.size(22.dp))}}}
@Composable
internal fun Apex619ModelCard(title:String,subtitle:String,selected:Boolean,ready:Boolean,onClick:()->Unit){
 Surface(onClick=onClick,color=if(selected)Color(0xFF303030)else Color.Transparent,shape=RoundedCornerShape(10.dp),modifier=Modifier.fillMaxWidth()){
  Row(Modifier.defaultMinSize(minHeight=48.dp).padding(horizontal=12.dp,vertical=7.dp),verticalAlignment=Alignment.CenterVertically){
   Column(Modifier.weight(1f).padding(end=8.dp),verticalArrangement=Arrangement.spacedBy(1.dp)){
    Text(title,fontSize=15.sp,lineHeight=18.sp,color=S619Text,fontWeight=FontWeight.SemiBold,maxLines=1,overflow=TextOverflow.Ellipsis)
    Text(if(ready)subtitle else "Bağlantı gerekli",fontSize=11.sp,lineHeight=13.sp,color=S619Muted,maxLines=1,overflow=TextOverflow.Ellipsis)
   }
   Box(Modifier.size(22.dp),contentAlignment=Alignment.Center){
    if(selected)Icon(Icons.Default.Check,"Seçili",tint=S619Text,modifier=Modifier.size(20.dp))
    else if(!ready)Icon(Icons.Default.Lock,"Bağlantı gerekli",tint=S619Muted,modifier=Modifier.size(16.dp))
   }
  }
 }
}

private fun fkPresenceActivity(context: android.content.Context): android.app.Activity? {
 var c=context
 repeat(8){if(c is android.app.Activity)return c as android.app.Activity; val wrapped=c as? android.content.ContextWrapper ?: return null; val base=wrapped.baseContext; if(base===c)return null;c=base};return null
}
