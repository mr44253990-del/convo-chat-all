package com.ebchat.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import coil.compose.AsyncImage
import com.ebchat.R
import com.ebchat.data.Story
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * v7.2 — "Your story archive": a browsable list of the signed-in user's own
 * stories from the live story list.
 *
 * This is honest about what it is: stories live 12 hours and the loader
 * deletes expired ones, so the archive can only show stories that still exist.
 * Highlighted stories (Phase F) never expire, so they stay listed here after
 * 12 hours — that is what makes this an archive rather than a re-listing of
 * the strip. Every number shown is real: the viewer count is
 * `story.viewers.size`, the time left is computed from the real timestamp by
 * [StoryRing.remainingLabel], and there is no fake view or fake count anywhere.
 *
 * Tapping a row opens that story in the existing viewer via [onStorySelected].
 */
@Composable
fun StoryArchiveDialog(
    myStories: List<Story>,
    onStorySelected: (Story) -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(onDismissRequest = onDismiss) {
        // v7.3 warm glass: translucent warm surface with a coral rim over the
        // warm background, 28dp corners like the rest of the warm language.
        Surface(
            shape = RoundedCornerShape(WarmGlassTokens.CornerCard),
            color = WarmGlassTokens.GlassSurfaceStrong,
            border = androidx.compose.foundation.BorderStroke(1.dp, WarmGlassTokens.Coral.copy(alpha = .35f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.fillMaxWidth().padding(20.dp)) {
                Text(tr("Your story archive"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(4.dp))
                Text(
                    tr("Stories you posted. Highlighted stories stay saved here after 12 hours."),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(12.dp))
                if (myStories.isEmpty()) {
                    Text(
                        tr("No stories yet — stories you post will appear here."),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().heightIn(max = 460.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(myStories, key = { it.id }) { story ->
                            val thumb = story.imageUrl.ifBlank { story.senderProfilePic }
                            val kind = when {
                                story.videoUrl.isNotBlank() -> tr("Video story")
                                story.imageUrl.isNotBlank() -> tr("Photo story")
                                else -> tr("Text story")
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth()
                                    .clip(RoundedCornerShape(WarmGlassTokens.CornerTile))
                                    .background(WarmGlassTokens.Peach.copy(alpha = .55f))
                                    .border(1.dp, WarmGlassTokens.GlassBorder, RoundedCornerShape(WarmGlassTokens.CornerTile))
                                    .clickable { onStorySelected(story); onDismiss() }
                                    .padding(10.dp)
                            ) {
                                AsyncImage(
                                    model = thumb.ifBlank { null },
                                    contentDescription = kind,
                                    error = painterResource(R.drawable.img_app_logo),
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.size(54.dp).clip(RoundedCornerShape(14.dp))
                                        .border(2.dp, if (story.highlighted) Color(0xFFFFD166) else Color.Transparent, RoundedCornerShape(14.dp))
                                )
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        story.text.ifBlank { kind },
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        SimpleDateFormat("dd MMM, hh:mm a", Locale.getDefault()).format(Date(story.timestamp)),
                                        fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            "${story.viewers.size} viewers",
                                            fontSize = 11.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            StoryRing.remainingLabel(story.timestamp, story.highlighted),
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = if (story.highlighted) Color(0xFFB8860B) else MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        if (story.audioTitle.isNotBlank()) {
                                            Spacer(Modifier.width(8.dp))
                                            Icon(Icons.Default.MusicNote, "Has music", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(13.dp))
                                        }
                                    }
                                }
                                if (story.highlighted) {
                                    Box(
                                        Modifier.size(30.dp).clip(CircleShape).background(Color(0xFFFFD166)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(Icons.Default.Star, "Highlighted story", tint = Color(0xFF3A2B00), modifier = Modifier.size(16.dp))
                                    }
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onDismiss) { Text(tr("Close"), color = WarmGlassTokens.CoralDeep, fontWeight = FontWeight.Bold) }
                }
            }
        }
    }
}
