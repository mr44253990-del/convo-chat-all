# Backup & Storage — v7

## Single-file rule

Local chat backup keeps **exactly one file**, always with the same name:

- **File name:** `convo-chat-backup-v7.json`
- **Location:** the user-chosen SAF folder when one is set, otherwise the
  app-specific backup directory (`getExternalFilesDir()/backups/`, falling
  back to `filesDir/backups/`).
- **Backup** atomically overwrites that same file (write to
  `convo-chat-backup-v7.json.tmp` in the same directory, then rename).
  It never creates timestamped, suffixed (`(1)`, `(2)`) or per-account copies.
- **Restore** reads that same file only.
- `TextBackupManager.listBackupFiles()` returns at most one entry — the
  single file. Legacy v6 files are not listed there.

## Format (backward compatible)

The file format is unchanged from v6, so v6 backups still restore:

- Outer JSON envelope: `magic` / `salt` / `iv` / `ciphertext`
  (AES-256-GCM, PBKDF2-HmacSHA256, 120 000 iterations, key from the account uid).
- Inner JSON: `magic = CONVO_TEXT_BACKUP_V1`, `uid`, `createdAt`, `updatedAt`,
  `users`, `messages`, `groups`, `groupMessages` (chats only — stories/posts
  are re-downloaded and are not backed up).
- v7 only changes the file **name and location**, never the format.
  Backup merges the current Room cache with the previous file contents
  (by id), so a backup can never shrink the saved history.

## Legacy cleanup

v6 left copies in several places (`convo-text-backup-<uid>*.cbackup` in
Documents/MediaStore, the app-private `secret_backups/` copy, v6-named files
in the SAF folder, stray files in the backup directory).

`TextBackupManager.cleanupLegacyBackups(context, uid)`:

1. If the single v7 file already exists and is valid, deletes all legacy files.
2. Otherwise migrates the **newest valid** legacy file into the single file
   first, then deletes every legacy file.
3. If no legacy file is valid, keeps the newest one (for manual recovery)
   and deletes the rest.

Export and restore also delete legacy copies, but only after the single-file
write has succeeded. Cleanup never deletes the single file itself, and never
deletes anything before a migration write succeeds.

## Backup health

`TextBackupManager.verifyBackup(context, uid)` parses the single file's
header (envelope + inner magic/uid/message counts) **without restoring**
anything into the database, and returns `BackupHealth`:

- `lastBackupAt` — `updatedAt` from the file (0 = never)
- `sizeBytes` — file size in bytes
- `messageCount` — messages + group messages in the file
- `isValid` — true only when the file decrypts and belongs to this account
- `reason` — human-readable failure reason when invalid

The backup screen (`ChatBackupUi.ChatBackupDialog`) shows this as a big
status card (Last backup date/time, Size, Messages, Valid/Invalid), a single
**Back up now** button, a single **Restore** button, the line
“One file only — old backups are cleaned up automatically”, and a manual
**Clean up old backup files** action that reports how many files were removed.

## Restore confirmation

Restore is destructive: it replaces the chats on the phone with the chats
from the backup. The UI always asks first
(“Restore will replace current chats”) and only restores after the user
confirms. Messages on the phone that are not in the backup are lost, so the
dialog tells the user to back up first if they want to keep them.

## Storage manager

`StorageManager` (`com.ebchat.data`) measures real on-phone usage only:

| Type | Source |
|---|---|
| Chats (text) | Room database files (`firechat_offline_cache_db` + `-wal`/`-shm`) |
| Messages per chat | Room `cached_messages` / `cached_group_messages` rows |
| Images | `filesDir/chat_media` copies a cached message points at + `received_media/<chatId>` |
| Voice / files | `received_media/<chatId>` files, classified by `<messageId>_<suffix>.<ext>` |
| Cache | `cacheDir` + `externalCacheDir` (Coil, ExoPlayer, camera/notification temp files) |

`computeStorage()` returns totals plus a per-chat breakdown (largest first)
with a display name resolved from groups/users. `StorageManagerUi`
(`StorageManagerScreen`) shows total used, the breakdown by type, and one
row per chat (size + Clear button).

### Safe delete

- `clearCache(chatId)` / `clearAllCache()` delete a downloaded copy **only
  when the cached message still carries a remote http(s) URL for that media**,
  so it can be downloaded again. Anything else is kept and reported as skipped.
- They never delete messages, the Room database, `sent_media` (the sender's
  preserved copy) or `chat_media` (a photo whose server copy was deleted
  after delivery may exist only there).
- `previewClearCache()` / `previewClearAllCache()` compute the exact result
  without deleting anything. The UI shows that preview (“will delete N files
  (X); M files will be kept because they may be the only copy”) and only
  deletes after the user confirms. Deletion itself never shows UI — the
  caller handles confirmation.
- Results are reported as `ClearResult(freedBytes, deletedFiles, skippedFiles,
  skippedBytes)`.
