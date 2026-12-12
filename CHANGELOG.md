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
- Drums: the import used to turn a song's whole drum part into snare. Drums are now split by sound (kick and toms, snare and claps, hi-hat and cymbals, cowbell) using the General MIDI drum map, each on its own track.
- Imported tracks keep the names the file gives them (e.g. "Ch 4 – Vocal Guide") and are listed in channel order.
- Note-block timing: notes are rounded to the nearest 50 ms tick instead of always the earlier one, which removes an uneven stagger on fast rhythms.
- Instrument changes are read in time order across all tracks.
- New `/midi admin reimport <song>|all`: rebuilds songs from their stored original `.mid`, to get the drum and name fixes on songs imported before 1.1.0. Keeps likes, plays, playlists and IDs; resets track edits. Skips songs that only have a rebuilt copy.
- Song lengths are stored in the database, so the mod's browser shows every song's length right away (existing songs are filled in on first start).
- The mod is told how far into a song playback is, instead of the server's clock time, so players whose PC clock differs from the server's no longer start mid-song or out of sync.
- Each instrument is fitted into its own note-block range on import. Bass and didgeridoo were placed two octaves too low and bells, chimes and xylophone two octaves too high, because every instrument was treated as a harp. Re-import older songs to fix them.
- Tracks can be shifted up to 3 octaves either way (was 1). In the chest track editor, right-click the transpose buttons to move a whole octave. On note blocks, notes pushed past the two-octave range wrap round by an octave instead of all landing on the top or bottom note.
- New admin actions for the mod: rename, set author, sustained toggle, broadcast radius.
- Removed the unused `midicraft.edit` permission and old dead code.
- Jar is about 160 KB (was 13.7 MB): Paper downloads the SQLite driver at startup.

## 1.0.0
- First release (Paper 26.2).
