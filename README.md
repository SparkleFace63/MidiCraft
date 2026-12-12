# MidiCraft

A Paper server plugin that lets a whole server import and listen to MIDI music. It has a song library browser, playlists, a shuffle radio, likes and song submissions. Players don't need a mod: everything works through chat commands and chest menus.

The optional **[MidiCraft Client](../MidiCraft-Client)** mod adds real-instrument soundfonts, an in-game piano-roll composer and its own menus.

<!-- TODO: screenshot or GIF of the song browser -->

## Features
- **Song library:** admins import `.mid` files, and players browse, search and play them.
- **Private or nearby playback:** play a song just for yourself, or broadcast it to players around you.
- **Radio:** endless shuffle of the whole library (`/midi play random`).
- **Playlists:** create, fill, shuffle-play, like, and pick an icon block.
- **Likes**, plus `/song` to see what's playing.
- **Submissions:** players suggest a song by link, and admins approve or reject it in a menu.
- **Track editor:** mute or change instruments per track on your own songs.
- **Safety limits** on imported files (tracks, notes, length, size).
- Stores everything in a built-in SQLite file, so no database setup is needed.

## Compatibility
| MidiCraft | Server | Java |
|---|---|---|
| 1.0.x | **Paper** (or forks like Purpur) 26.3+ | 25 |

This is a **Paper-only** plugin. It uses Paper's Adventure API and won't run on plain Spigot.

## Install (server owners)
1. Download `MidiCraft-x.y.z.jar` from [Releases](../../releases).
2. Put it in `plugins/` and **restart** the server. Don't use `/reload` or PlugMan: the plugin holds a database connection and a network channel, so a reload breaks them.
3. Give permissions (see below). **Every permission is off by default, even for ops.**
4. To import songs, put `.mid` files in `plugins/MidiCraft/midi/` and run `/midi admin import <file.mid> <song name>`.

## Commands
| Command | What it does |
|---|---|
| `/midi` | Open the menu |
| `/midi play <song>` · `/midi play random` · `/midi stop` | Play, radio, stop |
| `/midi search <words>` · `/midi info <song>` | Find songs |
| `/midi playlist create\|add\|remove\|play\|info\|like\|delete\|search\|setblock ...` | Playlists |
| `/midi suggest <url> <song name>` | Suggest a song. The URL must be a **direct download link** to a `.mid` file. |
| `/midi delete <song>` · `/midi tracks <song>` | Manage your own songs |
| `/song` · `/like` | Now playing, like the current song |
| `/midi admin import\|delete\|rename\|setauthor\|setblock\|setradius\|play\|stop\|soundfonts ...` | Admin tools |

## Permissions
| Permission | Who it's for |
|---|---|
| `midicraft.browse`, `.search`, `.play`, `.radio`, `.stop`, `.like`, `.list`, `.info` | Everyone |
| `midicraft.suggest`, `.playlist.create`, `.playlist.edit`, `.playlist.play`, `.delete.own`, `.tracks.own` | Everyone |
| `midicraft.broadcast` | Trusted players (nearby players hear your music) |
| `midicraft.compose` | Trusted players with the client mod (create and submit songs) |
| `midicraft.edit` | Staff with the client mod (edit approved songs) |
| `midicraft.admin` | Staff: everything above, plus the admin tools |

## Config (`plugins/MidiCraft/config.yml`)
| Option | Default | Meaning |
|---|---|---|
| `default-broadcast-radius` / `max-broadcast-radius` | 16 / 64 | How far broadcast music reaches |
| `max-songs-per-player` | 50 | Song limit per player (admins exempt) |
| `max-submission-size-mb` | 5 | Largest file `/midi suggest` accepts |
| `midi-max-tracks` / `midi-max-notes` / `midi-max-duration-ticks` | 32 / 100000 / 36000 | Limits on imported files |

## Building from source
Needs **JDK 25**. Gradle finds an installed JDK 25 by itself.
```
gradlew build
```
The jar ends up in `build/libs/`.

## License
[MIT](LICENSE) © SparkleFace63
