package com.midicraft.mod;

public final class ModProtocol {

    private ModProtocol() {}

    public static final String CHANNEL        = "midicraft:main";
    /** Bump whenever a packet is added, removed or changed. The mod must send the same number. */
    public static final byte   PROTOCOL_VERSION = 2;

    // Client → Server
    public static final byte C_HANDSHAKE               = 0x01;
    public static final byte C_REQUEST_SONG            = 0x02;
    // 0x03 retired (legacy single-shot submit); chunked C_SUBMIT_START/CHUNK is used instead
    public static final byte C_ACTION                  = 0x04;
    public static final byte C_PLAY_CLIENT_SIDE        = 0x05;
    public static final byte C_REQUEST_SONG_LIST       = 0x06;
    public static final byte C_REQUEST_PLAYLIST_LIST   = 0x07;
    public static final byte C_PLAY_PLAYLIST           = 0x08;
    public static final byte C_REQUEST_MY_PLAYLISTS    = 0x09;
    public static final byte C_SUBMIT_START            = 0x0A;
    public static final byte C_SUBMIT_CHUNK            = 0x0B;
    public static final byte C_REQUEST_PLAYLIST_DETAIL = 0x0C;
    public static final byte C_PLAYLIST_RENAME         = 0x0D;
    public static final byte C_PLAYLIST_ADD_SONG       = 0x0E;
    public static final byte C_PLAYLIST_REMOVE_SONG    = 0x0F;
    public static final byte C_PLAYLIST_DELETE         = 0x10;
    public static final byte C_LIKE_SONG               = 0x11;
    public static final byte C_ADMIN_GET_SUBMISSIONS   = 0x12;
    public static final byte C_ADMIN_APPROVE           = 0x13;
    public static final byte C_ADMIN_REJECT            = 0x14;
    public static final byte C_ADMIN_DELETE_SONG       = 0x15;
    public static final byte C_ADMIN_SET_BLOCK         = 0x16;
    public static final byte C_REQUEST_SONG_TRACKS     = 0x17;
    public static final byte C_SET_TRACK_INSTRUMENT    = 0x18;
    public static final byte C_REQUEST_SUBMISSION_DATA = 0x19;
    public static final byte C_SET_TRACK_VOLUME        = 0x1A;
    public static final byte C_SET_TRACK_MUTED         = 0x1B;
    public static final byte C_SET_TRACK_TRANSPOSE     = 0x1C;
    public static final byte C_SF_UPLOAD_START         = 0x1D;
    public static final byte C_SF_UPLOAD_CHUNK         = 0x1E;
    public static final byte C_REQUEST_SOUNDFONTS      = 0x1F;
    public static final byte C_LIVE_NOTE               = 0x20;
    public static final byte C_ADMIN_GET_PENDING_SF    = 0x21; // admin: list soundfonts awaiting approval
    public static final byte C_ADMIN_APPROVE_SF        = 0x22; // admin: approve a pending soundfont
    public static final byte C_ADMIN_REJECT_SF         = 0x23;
    public static final byte C_SET_PLAYLIST_BLOCK      = 0x24;
    public static final byte C_PLAYLIST_CREATE         = 0x25; // admin: reject a pending soundfont
    public static final byte C_ADMIN_RENAME_SONG       = 0x26; // admin: rename a song
    public static final byte C_ADMIN_SET_AUTHOR        = 0x27; // admin: change who a song is credited to
    public static final byte C_ADMIN_TOGGLE_SUSTAINED  = 0x28; // admin: toggle sustained notes server-wide
    public static final byte C_ADMIN_SET_RADIUS        = 0x29; // admin: set the broadcast radius
    public static final byte C_ADMIN_GET_SETTINGS      = 0x2A; // admin: ask for current settings

    // Server → Client
    public static final byte S_HANDSHAKE_ACK       = 0x01;
    public static final byte S_SONG_DATA           = 0x02;
    public static final byte S_NOW_PLAYING         = 0x03;
    public static final byte S_PLAYBACK_STOP       = 0x04;
    public static final byte S_SUBMIT_ACK          = 0x05;
    public static final byte S_ERROR               = 0x06;
    public static final byte S_SONG_LIST           = 0x07;
    public static final byte S_PLAYLIST_LIST       = 0x08;
    public static final byte S_MY_PLAYLIST_LIST    = 0x09;
    public static final byte S_PLAYLIST_DETAIL     = 0x0A;
    public static final byte S_PLAYLIST_ACK        = 0x0B;
    public static final byte S_ADMIN_SUBMISSIONS   = 0x0C;
    public static final byte S_ADMIN_ACK           = 0x0D;
    public static final byte S_SONG_TRACKS         = 0x0E;
    public static final byte S_SUBMISSION_DATA     = 0x0F;
    public static final byte S_SF_START            = 0x10;
    public static final byte S_SF_CHUNK            = 0x11;
    public static final byte S_LIVE_NOTE           = 0x12;
    public static final byte S_ADMIN_PENDING_SF    = 0x13; // list of soundfonts awaiting approval
    public static final byte S_SF_REJECTED         = 0x14; // tell uploader's client their soundfont was rejected
    public static final byte S_ADMIN_SETTINGS      = 0x15; // admin: sustained on/off, broadcast radius, max radius

    // ACTION byte values
    public static final byte ACTION_LIKE   = 0x01;
    public static final byte ACTION_SKIP   = 0x02;
    public static final byte ACTION_PAUSE  = 0x03;
    public static final byte ACTION_STOP   = 0x04;
}