# Smart Features — Convo Chat v7.0.0

WhatsApp-style smart messaging features added in v7.0.0. None of them existed
before this version. All new code lives in `com.ebchat.data` (`Message`,
`MessageActions`) and `com.ebchat.ui` (the `*Ui.kt` files below).
**ChatScreen.kt / ChatViewModel.kt were deliberately NOT edited** — the
coordinator owns that wiring; this doc tells it exactly how.

## What was added

| Feature | Files |
|---|---|
| Message model fields + `ChatFolder` enum | `data/Models.kt` (fields added only; nothing removed/renamed) |
| Edit / delete / view-once rules (pure logic) | `data/MessageActions.kt` |
| Edit + delete dialogs | `ui/MessageEditUi.kt` |
| View-once send toggle + bubble | `ui/ViewOnceUi.kt` |
| Chat-folder tabs + filter | `ui/ChatFoldersUi.kt` |
| GIF + sticker picker (Tenor) | `ui/GifStickerPicker.kt` |
| Voice-to-text (Groq Whisper) | `ui/VoiceTranscribeUi.kt` |
| In-chat translate (bn/en/ar/hi) | `ui/MessageTranslateUi.kt` |
| Pre-send image editor | `ui/ImageEditorUi.kt` |

## Limits (do not promise more than this)

- **Edit: 5 minutes.** Only the sender, within 5 minutes of
  `Message.timestamp`, while the message is not deleted/expired.
  `MessageActions.canEdit()` / `editBlockedReason()` enforce it;
  `applyEdit()` keeps the old body in `editHistory` and sets `edited`,
  `editedAt`, `editedText`. The bubble shows an "Edited" label
  (`EditedLabel`).
- **Delete for everyone: 1 hour.** Only the sender, within 1 hour.
  `applyDeleteForEveryone()` clears the body and all media/file URLs and sets
  `deletedForEveryone` / `deletedAt`; the bubble shows "This message was
  deleted" (`MessageActions.visibleText()`). Delete-for-me is local only
  (`deleteForMe()` filters the in-memory list; the server copy is untouched).
- **View-once: open exactly once.** `markViewOnceOpened()` strips the media
  URLs from the stored message and sets `viewOnceOpened`. The caller MUST
  persist that copy **before** showing the media, keeping the URL only in
  memory for that one viewing — otherwise a second open (or an app restart)
  would still show it. After opening, the bubble permanently shows
  "Opened — photo expired". Screenshots are blocked only while the viewer is
  open, via `applyViewOnceSecure(activity)` / `clearViewOnceSecure(activity)`
  (`FLAG_SECURE` on the Activity window); Compose alone cannot block them.
- **Disappearing messages:** `Message.expiresAt` already existed (epoch ms,
  `0` = persistent) and was **not** duplicated; `MessageActions.isExpired()`
  is the check.
- **GIF search needs a Tenor key.** See setup below. Without it the picker
  honestly says so; it never shows fake GIFs.
- **Transcription needs a Groq key.** See setup below. Without it the UI says
  "Transcription needs an API key (Groq Whisper, free tier) — ask admin".
  No transcript is ever invented.
- **Translate needs the AI path.** Without it the UI says translation needs
  configuration. The original text is never overwritten; translations are
  cached per language in `Message.translationCache`.
- **Image editor:** Crop is centre-square only, blur is a blurred rectangle
  (drag over a face). The original bitmap is never mutated — edits apply to a
  fresh copy on Send; Cancel keeps the original.

## API-key setup (admin only — no keys in source, no keys in BuildConfig)

- **Tenor (GIFs, free):** create a key at console.cloud.google.com (Tenor
  API), then add it in the Secrets panel / `res/values/strings.xml` as
  `<string name="tenor_api_key">YOUR_KEY_HERE</string>`.
  `TenorConfig.apiKey()` reads it at runtime with `getIdentifier()`, so the
  app still compiles and runs before the resource exists; a missing/blank/
  placeholder value is reported as "not set up yet". The client is
  `TenorClient` (Tenor v2 search); `parseGiphyResponse()` is included so the
  picker can later be fed from GIPHY without UI changes.
- **Groq Whisper (voice-to-text, free tier):** the Groq key is held
  server-side / in the admin Secrets panel like the other AI keys
  (`admin_secrets/ai`) and must never be shipped in the app. The coordinator
  passes a `transcribe` callback into `VoiceTranscriptionSection`; the
  supplied `GroqWhisperClient.transcribe(apiKey, audioUrl)` (multipart to
  `https://api.groq.com/openai/v1/audio/transcriptions`,
  model `whisper-large-v3-turbo`) is the reference implementation for a
  trusted caller. Note: it downloads the audio over HTTP(S), so a local
  `content://` voice URL must be uploaded / given a remote URL first.
- **Translate (Gemini):** reuses the existing AI path — no new key. The
  coordinator wires `MessageTranslateSection(translate = …)` to
  `viewModel.askAssistant("Translate the following chat message into natural
  <Language>. Return only the translation, preserving names, numbers, links,
  and formatting:\n\n<text>", emptyList()) { result -> … }` — the same call
  ChatScreen already uses for "Translate to Bengali (AI)".

## How ChatScreen / ChatViewModel should wire these (coordinator)

1. **Edit:** long-press menu → `EditMessageDialog(message, currentUserId,
   onSave = { newText -> MessageActions.applyEdit(message, newText, now,
   uid)?.let { viewModel.updateMessage(it) } })`. Gate the menu item with
   `canEdit()`. Persist the returned copy through the existing message-update
   path (RTDB/Firestore) so the other side sees the edit + "Edited" label.
2. **Delete:** long-press menu → `DeleteMessageDialog(...)`. `FOR_EVERYONE`
   → `applyDeleteForEveryone(...)` and persist the copy for all participants;
   `FOR_ME` → `MessageActions.deleteForMe(messages, id)` locally (and the
   existing local-hide path, if any).
3. **View-once:** send box gets `ViewOnceSendToggle` next to the photo
   button; when on, set `Message.viewOnce = true` on the outgoing image
   message. Incoming view-once bubble → `ViewOnceBubble(message, viewingUrl,
   onTapToView = { msg -> val url = msg.imageUrl; val opened =
   MessageActions.markViewOnceOpened(msg, now); if (opened != null) {
   viewModel.updateMessage(opened); viewingUrl = url } })`. Remember
   `FLAG_SECURE` while the viewer is open (handled inside `ViewOnceBubble`
   via the Activity).
4. **Folders:** HomeScreen maps its `User` list (+ `unreadCountsState`) and
   groups into `ChatListItem(id, title, isGroup, unreadCount, isArchived =
   ConversationPrefs.isArchived(context, id), lastMessageAt)`, shows
   `ChatFolderTabs`, and displays `filterChats(items, selectedFolder)`.
   Archived chats only appear under ARCHIVED.
5. **GIF/stickers:** attach-panel button → bottom sheet with
   `GifStickerPicker(onGifSelected = { gif -> send as image message with
   gif.gifUrl }, onStickerSelected = { token -> send token as text })`.
   Stickers need no key; they render via the existing `ConvoStickerView`.
6. **Transcribe:** under a voice bubble (`VoicePlayerBubble`), add
   `VoiceTranscriptionSection(voiceUrl, messageId, transcribe = …)` only
   when the Groq path is configured; otherwise pass `transcribe = null` and
   the needs-a-key state shows.
7. **Translate:** long-press menu gains a "Translate" item that opens
   `MessageTranslateSection(message, translate = { text, lang, cb ->
   viewModel.askAssistant(…prompt…, emptyList()) { cb(Result.success(it)) }
   }, onTranslated = { updated -> viewModel.updateMessage(updated) })`.
   The prompt must name the target language (`lang.label`); cache hits in
   `translationCache` skip the AI call automatically.
8. **Image editor:** before sending a picked photo, open
   `ImageEditorDialog(bitmap, onSend = { edited -> send edited },
   onDismiss = { /* keep original flow */ })`. Load the bitmap with
   `loadBitmapForEditing(context, uri)`.

## Files changed (v7 smart-features work only)

- Edited: `app/src/main/java/com/ebchat/data/Models.kt`
- New: `app/src/main/java/com/ebchat/data/MessageActions.kt`
- New: `app/src/main/java/com/ebchat/ui/MessageEditUi.kt`
- New: `app/src/main/java/com/ebchat/ui/ViewOnceUi.kt`
- New: `app/src/main/java/com/ebchat/ui/ChatFoldersUi.kt`
- New: `app/src/main/java/com/ebchat/ui/GifStickerPicker.kt`
- New: `app/src/main/java/com/ebchat/ui/VoiceTranscribeUi.kt`
- New: `app/src/main/java/com/ebchat/ui/MessageTranslateUi.kt`
- New: `app/src/main/java/com/ebchat/ui/ImageEditorUi.kt`
- New: `docs/SMART-FEATURES-V7.md` (this file)

## Verification notes

- No Gradle build was run (per task constraints); Kotlin was written against
  dependencies already in `gradle/libs.versions.toml` (Compose Material3,
  Coil 2.7.0, OkHttp 4.10.0, coroutines 1.10.2, Moshi/Retrofit available but
  not required — Tenor/Groq parsing uses `org.json`, already on Android).
- `expiresAt` already existed on `Message` as `Long = 0L`, so it was kept
  as-is and **not** duplicated as `Long?`.
- No secrets, keys or tokens are hard-coded anywhere in this work.

## Wiring status — 2026-11-29

Wired into the app (commits `6d5f481`, `0bbca54`, `0d05060`): Edit/Delete/
Translate dialogs, view-once toggle + `ViewOnceBubble`, GIF/sticker picker,
`ImageEditorDialog` for single photos, `VoiceTranscriptionSection`
(`transcribe = null` — honestly reports that transcription needs an admin
Groq key), and `ChatFolderTabs` on the chat list. Theme picker points at the
6 `CURATED_THEMES` (see `docs/DESIGN-V7.md` wiring note for the
`ChatThemes.kt` name-shadow fix). CI green (run 46238946083 for the ChatScreen
commit; later commits re-ran the same pipeline). Still NOT tested on a real
phone: view-once expiry, edit/delete windows, GIF search with a real Tenor
key, and the image editor all need device checks.
