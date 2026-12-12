# Changelog

## 1.1.0
**Needs MidiCraft Client 1.1.x if players use the mod.** 1.0 mods are told to update and run without mod features.

- Runs on Paper 26.3 (and forks like Purpur).
- Mod handshake checks the protocol version. Mismatched mods get a clear chat message instead of broken packets.
- `max-songs-per-player` is now enforced (songs plus pending submissions; admins exempt; 0 = no limit).
- `/midi admin setradius` and `/midi admin sustained` are saved to config and survive restarts.
- `/midi suggest` only downloads from public web addresses (blocks local and private network addresses), and its help explains direct download links.
- Mod uploads are size-checked against `max-submission-size-mb`, one upload per player, cleaned up on logout.
- Track changes from the mod follow the same rule as `/midi tracks`: your own songs only, unless you're an admin.
- Renaming a song no longer rewrites all its notes.
- New admin actions for the mod: rename, set author, sustained toggle, broadcast radius.
- Removed the unused `midicraft.edit` permission and old dead code.
- Jar is about 160 KB (was 13.7 MB): Paper downloads the SQLite driver at startup.

## 1.0.0
- First release (Paper 26.2).
