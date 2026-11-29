package com.ebchat.ui

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.ebchat.data.IncomingSharePayload

/**
 * Incoming share hub (Phase B, §6): friends only, live search, a preview card
 * (photo thumbnail / file / link / text), a multi-chat checklist and a
 * "sent" confirmation. One share can go to several chats at once; each chat
 * still gets its own message (and its own upload — see the note in
 * docs/PHASE-B-v7.1.md).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun IncomingShareHub(payload: IncomingSharePayload,viewModel:ChatViewModel,onCreatePost:()->Unit,onDismiss:()->Unit,onOpenChat:(com.ebchat.data.User)->Unit={}){
 val context=LocalContext.current;val users by viewModel.usersState.collectAsState();var mode by remember{mutableStateOf("home")};var uploading by remember{mutableStateOf(false)};var progress by remember{mutableIntStateOf(0)}
 // Multi-chat send state: checklist selection, in-flight flag, sent count.
 val selected = remember { mutableStateListOf<String>() }
 var sending by remember { mutableStateOf(false) }
 var sentTo by remember { mutableIntStateOf(0) }
 var sendFailed by remember { mutableStateOf("") }
 ModalBottomSheet(onDismissRequest=onDismiss,shape=RoundedCornerShape(topStart=32.dp,topEnd=32.dp)){
  Column(Modifier.fillMaxWidth().padding(horizontal=18.dp).padding(bottom=28.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
   Row(verticalAlignment=Alignment.CenterVertically){Icon(Icons.Default.Share,null,tint=MaterialTheme.colorScheme.primary);Spacer(Modifier.width(9.dp));Column{Text("Share with Convo",style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.Black);Text(payload.mimeType,color=MaterialTheme.colorScheme.onSurfaceVariant)}}
   // Preview card: what is actually being shared.
   val firstUri = payload.uris.firstOrNull()
   val firstMime = firstUri?.let { runCatching { context.contentResolver.getType(it) }.getOrNull() } ?: payload.mimeType
   Surface(shape=RoundedCornerShape(18.dp),color=MaterialTheme.colorScheme.surfaceVariant.copy(.55f)){
    Row(Modifier.fillMaxWidth().padding(12.dp),verticalAlignment=Alignment.CenterVertically){
     if(firstUri!=null&&firstMime.startsWith("image/")){
      AsyncImage(firstUri,null,contentScale=ContentScale.Crop,modifier=Modifier.size(64.dp).clip(RoundedCornerShape(12.dp)))
      Spacer(Modifier.width(10.dp))
     }else{
      Surface(shape=CircleShape,color=MaterialTheme.colorScheme.primaryContainer){Icon(if(firstUri!=null&&firstMime.startsWith("video/"))Icons.Default.Movie else if(firstUri!=null)Icons.Default.AttachFile else Icons.Default.TextFields,null,tint=MaterialTheme.colorScheme.primary,modifier=Modifier.padding(10.dp))}
      Spacer(Modifier.width(10.dp))
     }
     Column(Modifier.weight(1f)){
      Text(when{firstUri!=null&&firstMime.startsWith("image/")->"Photo";firstUri!=null&&firstMime.startsWith("video/")->"Video";firstUri!=null->"File · $firstMime";else->"Text"},fontWeight=FontWeight.Bold)
      if(payload.text.isNotBlank())Text(payload.text.take(300),color=MaterialTheme.colorScheme.onSurfaceVariant)
     }
    }
   }
   if(uploading){LinearProgressIndicator(progress={progress/100f},modifier=Modifier.fillMaxWidth());Text("Uploading • $progress%")}
   else if(sentTo>0){
    // "Sent" confirmation — the user sees exactly how many chats got it.
    Column(Modifier.fillMaxWidth().padding(vertical=8.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(8.dp)){
     Icon(Icons.Default.CheckCircle,null,tint=MaterialTheme.colorScheme.primary,modifier=Modifier.size(48.dp))
     Text("Sent to $sentTo ${if(sentTo==1)"chat" else "chats"}",fontWeight=FontWeight.ExtraBold,style=MaterialTheme.typography.titleMedium)
     if(sendFailed.isNotBlank())Text(sendFailed,color=MaterialTheme.colorScheme.error)
     Button(onClick=onDismiss,modifier=Modifier.fillMaxWidth().height(50.dp),shape=RoundedCornerShape(18.dp)){Text("Done")}
    }
   }
   else if(mode=="home"){
    ShareChoice(Icons.Default.AutoStories,"Story","Photo or video story"){
      val uri=payload.uris.firstOrNull();val mime=uri?.let{context.contentResolver.getType(it)}?:payload.mimeType
      if(uri==null||(!mime.startsWith("image/")&&!mime.startsWith("video/"))){Toast.makeText(context,"Only photo/video can be a story",Toast.LENGTH_LONG).show()}else{uploading=true;viewModel.uploadUriToSupabase(uri,"shared_story_${System.currentTimeMillis()}",mime,-1,{p,_->progress=p},{url->viewModel.uploadStory(payload.text.take(300),if(mime.startsWith("image/"))url else "",if(mime.startsWith("video/"))url else ""){uploading=false;Toast.makeText(context,"Story published",Toast.LENGTH_SHORT).show();onDismiss()}},{uploading=false;Toast.makeText(context,it,Toast.LENGTH_LONG).show()})}
    }
    ShareChoice(Icons.Default.Chat,"Chat","Choose friends and send") { mode="chat" }
    ShareChoice(Icons.Default.DynamicFeed,"Post","Open Post Studio with this content") { viewModel.prepareExternalShare(payload);onDismiss();onCreatePost() }
   }else{
    TextButton(onClick={mode="home"}){Icon(Icons.Default.ArrowBack,null);Spacer(Modifier.width(5.dp));Text("Share options")}
    var shareQuery by remember{mutableStateOf("")}
    val me by viewModel.currentUserState.collectAsState()
    val friendIds=me?.friends?.toSet().orEmpty()
    val friends=remember(users,friendIds,shareQuery){users.filter{it.uid in friendIds&&(shareQuery.isBlank()||it.name.contains(shareQuery.trim(),true)||it.username.contains(shareQuery.trim().removePrefix("@"),true))}.distinctBy{it.uid}.sortedBy{it.name.lowercase()}}
    OutlinedTextField(shareQuery,{shareQuery=it},placeholder={Text("Search friends")},leadingIcon={Icon(Icons.Default.Search,null)},singleLine=true,shape=RoundedCornerShape(18.dp),modifier=Modifier.fillMaxWidth())
    if(friends.isEmpty())Text(if(friendIds.isEmpty())"You can share only with friends. Add friends first." else "No friend matches \"$shareQuery\"",color=MaterialTheme.colorScheme.onSurfaceVariant)
    LazyColumn(Modifier.heightIn(max=340.dp)){items(friends,key={it.uid}){person->
     val isSel=person.uid in selected
     ListItem(headlineContent={Text(person.name,fontWeight=FontWeight.Bold)},supportingContent={Text("@${person.username}")},leadingContent={AsyncImage(person.profileImageUrl.ifBlank{null},person.name,Modifier.size(44.dp).clip(CircleShape))},
      trailingContent={Box(Modifier.size(24.dp).clip(CircleShape).background(if(isSel)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface).border(2.dp,if(isSel)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,CircleShape),contentAlignment=Alignment.Center){if(isSel)Icon(Icons.Default.Check,null,tint=androidx.compose.ui.graphics.Color.White,modifier=Modifier.size(16.dp))}},
      modifier=Modifier.clip(RoundedCornerShape(18.dp)).clickable{if(isSel)selected.remove(person.uid) else selected.add(person.uid)})}}
    Button(
     onClick={
      val targets=friends.filter{it.uid in selected}
      if(targets.isEmpty())return@Button
      sending=true;sendFailed=""
      var done=0;var failed=0
      targets.forEach{person->
       viewModel.sendExternalShareToUser(person,payload){ok,msg->
        done++;if(!ok)failed++
        if(done>=targets.size){
         sending=false;sentTo=targets.size-failed
         if(failed>0)sendFailed="$failed ${if(failed==1)"chat" else "chats"} failed — try again"
         if(sentTo==0&&failed>0)Toast.makeText(context,msg,Toast.LENGTH_LONG).show()
        }
       }
      }
     },
     enabled=selected.isNotEmpty()&&!sending,
     modifier=Modifier.fillMaxWidth().height(50.dp),shape=RoundedCornerShape(18.dp)
    ){
     if(sending)CircularProgressIndicator(Modifier.size(18.dp),color=MaterialTheme.colorScheme.onPrimary,strokeWidth=2.dp)
     else Icon(Icons.Default.Send,null)
     Spacer(Modifier.width(8.dp))
     Text(if(sending)"Sending…" else if(selected.isEmpty())"Select friends" else "Send to ${selected.size}")
    }
   }
  }
 }
}

@Composable private fun ShareChoice(icon:androidx.compose.ui.graphics.vector.ImageVector,title:String,body:String,onClick:()->Unit){Surface(onClick=onClick,shape=RoundedCornerShape(22.dp),color=MaterialTheme.colorScheme.surfaceVariant.copy(.58f)){Row(Modifier.fillMaxWidth().padding(15.dp),verticalAlignment=Alignment.CenterVertically){Surface(shape=CircleShape,color=MaterialTheme.colorScheme.primaryContainer){Icon(icon,null,tint=MaterialTheme.colorScheme.primary,modifier=Modifier.padding(10.dp))};Spacer(Modifier.width(12.dp));Column(Modifier.weight(1f)){Text(title,fontWeight=FontWeight.ExtraBold);Text(body,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)};Icon(Icons.Default.ChevronRight,null)}}}
