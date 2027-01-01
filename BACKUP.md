# Recovering a Quill journal

Open **Settings → Backup and restore** after closing the editor. If saving the draft failed, retry before continuing. Select **Create backup**, choose a fresh file in a location you control, and enter a strong, unique passphrase twice. Store the passphrase separately. Losing it prevents recovery. Document providers may synchronize files to another device or cloud service.

Use **Show passphrase** to check what you typed. When creating a backup, this reveals both fields. The confirmation turns red when the fields differ and green when they match. A match checks spelling only. Creation also requires at least 12 characters. Quill hides the passphrase again when you leave the app.

Keep the previous good file until Quill has reopened and verified the new one. Cancelled operations can leave an empty or partial file. Only a successful check updates the local verification time. This time describes a past check and cannot guarantee that the file still exists or includes newer edits.

To recover on another installation, copy the verified `.quill` file and open **Settings → Backup and restore → Open backup to restore** in an empty journal. Enter the passphrase, review the counts, then select **Restore journal**. The destination retains its own device key and settings. Never uninstall or clear a populated journal to make room for a restore.

If interrupted, use **Compare with journal** on the same file before retrying. A match means every backed-up record agrees with the current journal. A difference can also reflect later edits. Keep both copies if they differ. Restore will refuse any journal containing entries, moods, drafts or import history. Quill does not merge backups.

## Format v1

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
