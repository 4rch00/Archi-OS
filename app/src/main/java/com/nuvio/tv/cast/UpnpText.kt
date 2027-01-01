package com.nuvio.tv.cast

/** Everything the receiver reads and writes, as plain text: what a PC or a phone asks, and what it expects to hear. */
internal object UpnpText {
    const val TRANSPORT = "urn:schemas-upnp-org:service:AVTransport:1"
    const val RENDERING = "urn:schemas-upnp-org:service:RenderingControl:1"
    const val CONNECTION = "urn:schemas-upnp-org:service:ConnectionManager:1"
    const val DEVICE = "urn:schemas-upnp-org:device:MediaRenderer:1"

    private val types = listOf(
        "video/mp4", "video/x-matroska", "video/webm", "video/mp2t", "video/vnd.dlna.mpeg-tts", "video/mpeg", "video/x-msvideo", "video/avi", "video/quicktime", "video/x-ms-wmv",
        "application/x-mpegURL", "application/vnd.apple.mpegurl", "application/dash+xml",
        "audio/mpeg", "audio/mp4", "audio/x-m4a", "audio/flac", "audio/x-flac", "audio/wav", "audio/x-wav", "audio/ogg", "audio/L16", "audio/x-ms-wma",
    )
    val sink = types.joinToString(",") { "http-get:*:$it:*" }

    fun xml(text: String) = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&apos;")

    private val codes = Regex("&(#x?[0-9a-fA-F]+|amp|lt|gt|quot|apos);")

    fun plain(text: String) = codes.replace(text) { found ->
        when (val code = found.groupValues[1]) {
            "amp" -> "&"
            "lt" -> "<"
            "gt" -> ">"
            "quot" -> "\""
            "apos" -> "'"
            else -> runCatching { String(Character.toChars(if (code[1] == 'x') code.drop(2).toInt(16) else code.drop(1).toInt())) }.getOrDefault("")
        }
    }

    fun tag(text: String, name: String): String? =
        Regex("<(?:\\w+:)?$name(?:\\s[^>]*)?>(.*?)</(?:\\w+:)?$name>", RegexOption.DOT_MATCHES_ALL).find(text)?.groupValues?.get(1)?.trim()

    /** The title out of the description a sender adds to an address. */
    fun title(metadata: String?): String? = metadata?.let { tag(plain(it), "title") }?.let(::plain)?.takeIf { it.isNotBlank() }?.take(200)

    /** Only addresses a player opens by itself: nothing on the TV's own storage. */
    fun playable(address: String?): Boolean = address != null && (address.startsWith("http://", true) || address.startsWith("https://", true)) && address.length < 8_000

    fun time(ms: Long): String {
        val s = (ms / 1000).coerceAtLeast(0)
        return String.format(java.util.Locale.ROOT, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
    }

    fun millis(text: String?): Long? {
        val parts = text?.trim()?.split(':')?.takeIf { it.size == 3 } ?: return null
        val s = parts[2].toDoubleOrNull()?.takeIf { it >= 0 } ?: return null
        val h = parts[0].toLongOrNull()?.takeIf { it >= 0 } ?: return null
        val m = parts[1].toLongOrNull()?.takeIf { it >= 0 } ?: return null
        return (h * 3600 + m * 60) * 1000 + (s * 1000).toLong()
    }

    fun answer(service: String, action: String, values: List<Pair<String, String>>) =
        "<?xml version=\"1.0\" encoding=\"utf-8\"?><s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\"><s:Body>" +
            "<u:${action}Response xmlns:u=\"$service\">${values.joinToString("") { (k, v) -> "<$k>${xml(v)}</$k>" }}</u:${action}Response></s:Body></s:Envelope>"

    fun fault(code: Int, text: String) =
        "<?xml version=\"1.0\" encoding=\"utf-8\"?><s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\"><s:Body><s:Fault>" +
            "<faultcode>s:Client</faultcode><faultstring>UPnPError</faultstring><detail><UPnPError xmlns=\"urn:schemas-upnp-org:control-1-0\"><errorCode>$code</errorCode><errorDescription>$text</errorDescription></UPnPError></detail></s:Fault></s:Body></s:Envelope>"

    fun device(name: String, id: String): String {
        fun service(type: String, short: String) =
            "<service><serviceType>$type</serviceType><serviceId>urn:upnp-org:serviceId:$short</serviceId><SCPDURL>/$short.xml</SCPDURL><controlURL>/control/$short</controlURL><eventSubURL>/event/$short</eventSubURL></service>"
        return "<?xml version=\"1.0\" encoding=\"utf-8\"?><root xmlns=\"urn:schemas-upnp-org:device-1-0\" xmlns:dlna=\"urn:schemas-dlna-org:device-1-0\"><specVersion><major>1</major><minor>0</minor></specVersion><device>" +
            "<deviceType>$DEVICE</deviceType><friendlyName>${xml(name)}</friendlyName><manufacturer>Archi OS</manufacturer><modelName>Archi OS</modelName><UDN>uuid:$id</UDN><dlna:X_DLNADOC>DMR-1.50</dlna:X_DLNADOC>" +
            "<serviceList>${service(TRANSPORT, "AVTransport")}${service(RENDERING, "RenderingControl")}${service(CONNECTION, "ConnectionManager")}</serviceList></device></root>"
    }

    /** What a service can do; Windows reads this before it offers the TV. Each action: its name, what goes in and what comes out. */
    private class Action(val name: String, val into: List<String> = emptyList(), val out: List<String> = emptyList())

    private val actions = mapOf(
        "AVTransport" to listOf(
            Action("SetAVTransportURI", listOf("InstanceID", "CurrentURI:AVTransportURI", "CurrentURIMetaData:AVTransportURIMetaData")),
            Action("GetMediaInfo", listOf("InstanceID"), listOf("NrTracks:NumberOfTracks", "MediaDuration:CurrentMediaDuration", "CurrentURI:AVTransportURI", "CurrentURIMetaData:AVTransportURIMetaData", "NextURI:NextAVTransportURI", "NextURIMetaData:NextAVTransportURIMetaData", "PlayMedium:PlaybackStorageMedium", "RecordMedium:RecordStorageMedium", "WriteStatus:RecordMediumWriteStatus")),
            Action("GetTransportInfo", listOf("InstanceID"), listOf("CurrentTransportState:TransportState", "CurrentTransportStatus:TransportStatus", "CurrentSpeed:TransportPlaySpeed")),
            Action("GetPositionInfo", listOf("InstanceID"), listOf("Track:CurrentTrack", "TrackDuration:CurrentTrackDuration", "TrackMetaData:CurrentTrackMetaData", "TrackURI:CurrentTrackURI", "RelTime:RelativeTimePosition", "AbsTime:AbsoluteTimePosition", "RelCount:RelativeCounterPosition", "AbsCount:AbsoluteCounterPosition")),
            Action("GetDeviceCapabilities", listOf("InstanceID"), listOf("PlayMedia:PossiblePlaybackStorageMedia", "RecMedia:PossibleRecordStorageMedia", "RecQualityModes:PossibleRecordQualityModes")),
            Action("GetTransportSettings", listOf("InstanceID"), listOf("PlayMode:CurrentPlayMode", "RecQualityMode:CurrentRecordQualityMode")),
            Action("GetCurrentTransportActions", listOf("InstanceID"), listOf("Actions:CurrentTransportActions")),
            Action("Play", listOf("InstanceID", "Speed:TransportPlaySpeed")), Action("Pause", listOf("InstanceID")), Action("Stop", listOf("InstanceID")),
            Action("Seek", listOf("InstanceID", "Unit:A_ARG_TYPE_SeekMode", "Target:A_ARG_TYPE_SeekTarget")), Action("Next", listOf("InstanceID")), Action("Previous", listOf("InstanceID")),
        ),
        "RenderingControl" to listOf(
            Action("GetVolume", listOf("InstanceID", "Channel:A_ARG_TYPE_Channel"), listOf("CurrentVolume:Volume")), Action("SetVolume", listOf("InstanceID", "Channel:A_ARG_TYPE_Channel", "DesiredVolume:Volume")),
            Action("GetMute", listOf("InstanceID", "Channel:A_ARG_TYPE_Channel"), listOf("CurrentMute:Mute")), Action("SetMute", listOf("InstanceID", "Channel:A_ARG_TYPE_Channel", "DesiredMute:Mute")),
            Action("ListPresets", listOf("InstanceID"), listOf("CurrentPresetNameList:PresetNameList")), Action("SelectPreset", listOf("InstanceID", "PresetName:A_ARG_TYPE_PresetName")),
        ),
        "ConnectionManager" to listOf(
            Action("GetProtocolInfo", out = listOf("Source:SourceProtocolInfo", "Sink:SinkProtocolInfo")), Action("GetCurrentConnectionIDs", out = listOf("ConnectionIDs:CurrentConnectionIDs")),
            Action("GetCurrentConnectionInfo", listOf("ConnectionID:A_ARG_TYPE_ConnectionID"), listOf("RcsID:A_ARG_TYPE_RcsID", "AVTransportID:A_ARG_TYPE_AVTransportID", "ProtocolInfo:A_ARG_TYPE_ProtocolInfo", "PeerConnectionManager:A_ARG_TYPE_ConnectionManager", "PeerConnectionID:A_ARG_TYPE_ConnectionID", "Direction:A_ARG_TYPE_Direction", "Status:A_ARG_TYPE_ConnectionStatus")),
        ),
    )
    private val numbers = setOf("NumberOfTracks", "CurrentTrack", "A_ARG_TYPE_InstanceID", "RelativeCounterPosition", "AbsoluteCounterPosition", "A_ARG_TYPE_ConnectionID", "A_ARG_TYPE_RcsID", "A_ARG_TYPE_AVTransportID")
    private val allowed = mapOf(
        "TransportState" to listOf("STOPPED", "PLAYING", "TRANSITIONING", "PAUSED_PLAYBACK", "NO_MEDIA_PRESENT"), "TransportStatus" to listOf("OK", "ERROR_OCCURRED"), "A_ARG_TYPE_SeekMode" to listOf("TRACK_NR", "REL_TIME", "ABS_TIME"),
        "A_ARG_TYPE_Channel" to listOf("Master"), "A_ARG_TYPE_Direction" to listOf("Input", "Output"), "A_ARG_TYPE_ConnectionStatus" to listOf("OK", "Unknown"), "TransportPlaySpeed" to listOf("1"), "CurrentPlayMode" to listOf("NORMAL"), "A_ARG_TYPE_PresetName" to listOf("FactoryDefaults"),
    )

    fun abilities(short: String): String? {
        val all = actions[short] ?: return null
        fun state(argument: String) = argument.substringAfter(':').let { if (it == "InstanceID") "A_ARG_TYPE_InstanceID" else it }
        val states = all.flatMap { it.into + it.out }.map(::state).distinct() + if (short == "ConnectionManager") emptyList() else listOf("LastChange")
        val lists = all.joinToString("") { action ->
            val arguments = action.into.map { it to "in" } + action.out.map { it to "out" }
            "<action><name>${action.name}</name>" + (if (arguments.isEmpty()) "" else arguments.joinToString("", "<argumentList>", "</argumentList>") { (it, way) ->
                "<argument><name>${it.substringBefore(':')}</name><direction>$way</direction><relatedStateVariable>${state(it)}</relatedStateVariable></argument>"
            }) + "</action>"
        }
        val table = states.joinToString("") { name ->
            val events = name == "LastChange" || name in setOf("SourceProtocolInfo", "SinkProtocolInfo", "CurrentConnectionIDs")
            val type = when (name) { in numbers -> if (name.endsWith("CounterPosition") || name.startsWith("A_ARG_TYPE_") && name != "A_ARG_TYPE_InstanceID") "i4" else "ui4"; "Volume" -> "ui2"; "Mute" -> "boolean"; else -> "string" }
            "<stateVariable sendEvents=\"${if (events) "yes" else "no"}\"><name>$name</name><dataType>$type</dataType>" +
                allowed[name]?.joinToString("", "<allowedValueList>", "</allowedValueList>") { "<allowedValue>$it</allowedValue>" }.orEmpty() +
                (if (name == "Volume") "<allowedValueRange><minimum>0</minimum><maximum>100</maximum><step>1</step></allowedValueRange>" else "") + "</stateVariable>"
        }
        return "<?xml version=\"1.0\" encoding=\"utf-8\"?><scpd xmlns=\"urn:schemas-upnp-org:service-1-0\"><specVersion><major>1</major><minor>0</minor></specVersion><actionList>$lists</actionList><serviceStateTable>$table</serviceStateTable></scpd>"
    }

    /** What a PC that listens gets told when something changes. */
    fun change(short: String, state: String, volume: Int): String {
        val values = when (short) {
            "ConnectionManager" -> return properties("SourceProtocolInfo" to "", "SinkProtocolInfo" to sink, "CurrentConnectionIDs" to "0")
            "AVTransport" -> "AVT" to "<TransportState val=\"$state\"/><TransportStatus val=\"OK\"/><CurrentPlayMode val=\"NORMAL\"/><TransportPlaySpeed val=\"1\"/><CurrentTransportActions val=\"Play,Pause,Stop,Seek\"/>"
            else -> "RCS" to "<Volume channel=\"Master\" val=\"$volume\"/><Mute channel=\"Master\" val=\"0\"/>"
        }
        return properties("LastChange" to "<Event xmlns=\"urn:schemas-upnp-org:metadata-1-0/${values.first}/\"><InstanceID val=\"0\">${values.second}</InstanceID></Event>")
    }

    private fun properties(vararg values: Pair<String, String>) =
        "<?xml version=\"1.0\" encoding=\"utf-8\"?><e:propertyset xmlns:e=\"urn:schemas-upnp-org:event-1-0\">${values.joinToString("") { (k, v) -> "<e:property><$k>${xml(v)}</$k></e:property>" }}</e:propertyset>"
}
