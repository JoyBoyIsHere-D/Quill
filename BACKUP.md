# Recovering a Quill journal

Open **Settings → Backup and restore** after closing the editor. If saving the draft failed, retry before continuing. Select **Create backup**, choose a fresh file in a location you control, and enter a strong, unique passphrase twice. Store the passphrase separately. Losing it prevents recovery. Document providers may synchronize files to another device or cloud service.

Use **Show passphrase** to check what you typed. When creating a backup, this reveals both fields. The confirmation turns red when the fields differ and green when they match. A match means both fields contain the same text. Creation also requires at least 12 characters. Quill hides the passphrase again when you leave the app.

Keep the previous good file until Quill has reopened and verified the new one. Cancelled operations can leave an empty or partial file. Only a successful check updates the local verification time. This time describes a past check and cannot guarantee that the file still exists or includes newer edits.

To recover on another installation, copy the verified `.quill` file and open **Settings → Backup and restore → Open backup to restore** in an empty journal. Enter the passphrase, review the counts, then select **Restore journal**. The destination retains its own device key and settings. Never uninstall or clear a populated journal to make room for a restore.

If interrupted, use **Compare with journal** on the same file before retrying. A match means every backed-up record agrees with the current journal. A difference can also reflect later edits. Keep both copies if they differ. Restore will refuse any journal containing entries, moods, drafts or import history. Quill does not merge backups.

### Understanding verification

| What you see | What to do |
| --- | --- |
| Backup saved and verified | Keep that file. The timestamp records the last successful creation on this installation. Restoring or comparing an existing file does not update it. |
| Restore verification is unfinished | Select **Compare with journal** and choose the original file. A matching comparison clears the notice. Retry restore only if the journal is empty. |
| The journal and backup differ | Keep both. Check whether the file predates a new draft, edit or import. Comparison never merges records. |
| File cannot be verified | Check the passphrase, device unlock, free space and file access. Keep earlier copies and try a new file in a location that supports reading it back. |

## Optional schedule

Choose Daily or Weekly in **Backup schedule**. Backup reminders and automatic backups are separate opt-ins. Both options are off by default and share the same interval once enabled. Android determines the exact run time. A check just before the reminder is due can delay the notification until the next check. Allow notifications for reminders. Quill checks whether a verified backup is overdue and can notify you after an automatic failure. The notification contains no journal details.

Choose a dedicated folder and enter a passphrase twice to enable automatic backups. Quill creates and verifies the first file, then schedules new encrypted files. It saves a copy of the passphrase encrypted with a separate Android Keystore key for unattended use. Keep your own copy for recovery. Existing backups are never automatically deleted. Manage free space in the folder and keep an independent verified copy.

Turning automatic backups off removes the saved encrypted passphrase and requests release of the folder permission. It leaves the backup files in place. Turn the feature off and set it up again to switch folders or passphrases. Old files still require their original passphrases. Device authentication requirements, revoked folder access, insufficient storage and system scheduling restrictions can prevent a run. Check the verified time and make a manual backup before changing devices. A scheduled snapshot covers data already saved to encrypted storage. Changes still being typed may miss that snapshot. A folder provider can sync your files even though Quill requests no network permission.

## Plaintext portability

**Export TXT** and **Export JSON** create readable UTF-8 files in chronological order, with ID as the tie breaker. Choose a new private file after acknowledging the warning. Any partial output can still contain readable text. Quill checks the written file by reading it back. These exports cannot restore the journal.

- TXT includes local date and minute, zone when known, ordered mood symbols, optional title and body. It omits favorite status.
- JSON is an array of saved entries with id, day, minute, nullable zone, title, body, revision, createdAt, updatedAt, a Boolean favorite and an ordered moods array. Timestamps are milliseconds since the Unix epoch. Changing only a star leaves the revision and timestamps unchanged.
- Both exclude drafts, original import records, app settings and attachments.

**Review DailyLife file** accepts a converted DailyLife v1 JSON array up to 16 MiB and 10,000 records. Raw TXT and Quill JSON use different formats. Review the counts before confirming the first import. A byte-identical repeat preserves edits and adds nothing. Changed batches and ID collisions are blocked for separate reconciliation. A change in file formatting can change the batch digest even if the writing looks identical. Review the original file before retrying. Quill accepts one source batch per journal. Keep the original files. There is no automatic merge.

## Format v2 and compatibility

Builds with Favorites use Room schema v3 and write archive v2 for manual and automatic backups. They can compare and restore v1 files. All entries from v1 start unstarred. A comparison with a v1 file matches only when all saved entries are unstarred and every other record agrees. Keep a verified v1 file if you might need to restore to an earlier build. Earlier builds cannot open v2 backups.

Version 2 uses header version byte `02` and adds one byte immediately after each entry’s updated time in the encrypted payload. The only valid values are `00` for unstarred and `01` for starred. All other fields, counts, limits, ordering and encryption follow v1 below. For comparison the reader treats each missing v1 flag as a zero byte. A single changed star makes the snapshots differ.

## Format v1

The original Quill 0.4.0 release uses archive v1 with Room schema v2. The reader and writer share the same format for manual and automatic backups. The destination uses its own database key. Restore leaves its appearance, authentication, folder grants and backup schedule local.

The format is independent of the Room schema. All integers are big-endian. The public header contains ASCII `QUILL`, one version byte (`01`) and 16 fresh random salt bytes. The entire header is associated data. All remaining bytes are a [Tink AES-GCM-HKDF stream](https://developers.google.com/tink/streaming-aead/aes_gcm_hkdf_streaming) with SHA-256, 32-byte derived keys, 1 MiB ciphertext segments and zero extra offset. Derive the 32-byte input key with [Argon2id v1.3](https://www.rfc-editor.org/rfc/rfc9106.html), 65,536 KiB, three passes, four lanes, the header salt and exact UTF-8 passphrase bytes. The app uses Argon2Kt and Tink Android. No device secret travels with the file.

The encrypted payload starts with four 32-bit counts in the following order. Each section contains exactly its count of rows in ascending ID order. Strings have a signed 32-bit byte length followed by strict UTF-8. Only nullable fields allow length −1. Revisions and millisecond timestamps use signed 64-bit integers. Other numbers use signed 32-bit integers.

| Section | Fields in wire order |
| --- | --- |
| Entries | UUID, civil day, minute, nullable zone, title, body, revision, created time, updated time |
| Saved moods | Entry UUID, zero-based position, symbol. Sort by position within an entry. |
| Drafts | UUID, nullable entry UUID, base revision (zero for new entries), civil day, minute, nullable zone, title, body, mood count, ordered symbols, updated time |
| Import history | Entry UUID, source file SHA-256 in lowercase hex, one-based ordinal, exact stored original JSON string |

Days use YYYY-MM-DD and minutes use HH:mm. Zones are opaque. Draft revisions may predate the current revision. Two entries can share a minute. Validate the complete stream through authenticated EOF, including references, positions, unique IDs, draft ownership and import ordinals. Unknown versions require a compatible reader. Adding required fields or attachments requires a new version.

The reader accepts files up to 256 MiB, 100,000 entries, 100,000 drafts, 1,000,000 saved moods, 64 moods per record and 10,000 origins from one source. Each text field is limited to 1 MiB. Zones and individual mood symbols are limited to 256 bytes. Oversized journals must fail backup without truncation. Keep free space for a private ciphertext copy and the encrypted database transaction. The archive excludes preferences, device keys, app unlock settings, external media and the original source file itself.
