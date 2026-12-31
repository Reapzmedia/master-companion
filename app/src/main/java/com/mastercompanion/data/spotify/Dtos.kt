package com.mastercompanion.data.spotify

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class TokenDto(
    @SerialName("access_token") val accessToken: String,
    @SerialName("refresh_token") val refreshToken: String? = null,
    @SerialName("expires_in") val expiresIn: Long = 3600,
    val scope: String? = null,
)

@Serializable data class ImageDto(val url: String = "", val width: Int? = null)
@Serializable data class NamedDto(val name: String = "")

@Serializable
data class AlbumDto(
    val name: String = "",
    val images: List<ImageDto> = emptyList(),
    @SerialName("release_date") val releaseDate: String = "",
)

@Serializable
data class ShowDto(val name: String = "", val publisher: String = "", val images: List<ImageDto> = emptyList())

/** A track or a podcast episode. Local files have no id; episodes have `show` and `images` instead of `album`. */
@Serializable
data class ItemDto(
    val id: String? = null,
    val uri: String = "",
    val name: String = "",
    val type: String = "track",
    @SerialName("duration_ms") val durationMs: Long = 0,
    val artists: List<NamedDto> = emptyList(),
    val album: AlbumDto? = null,
    val show: ShowDto? = null,
    val images: List<ImageDto> = emptyList(),
) {
    fun toTrack(): Track {
        val art = (images.ifEmpty { album?.images.orEmpty() }.ifEmpty { show?.images.orEmpty() })
            .filter { it.url.isNotBlank() }.sortedByDescending { it.width ?: 0 }
        val episode = type == "episode"
        return Track(
            uri = uri.ifBlank { id?.let { "spotify:$type:$it" }.orEmpty() },
            id = id,
            title = name.ifBlank { "Unknown title" },
            artist = if (episode) show?.name.orEmpty() else artists.joinToString(", ") { it.name },
            album = if (episode) show?.publisher.orEmpty() else album?.name.orEmpty(),
            artUrl = art.firstOrNull()?.url,
            thumbUrl = art.lastOrNull()?.url,
            durationMs = durationMs,
            year = album?.releaseDate.orEmpty().take(4),
            isEpisode = episode,
        )
    }
}

@Serializable data class ContextDto(val type: String = "", val uri: String = "")

@Serializable
data class DeviceDto(
    val id: String? = null,
    val name: String = "",
    val type: String = "",
    @SerialName("is_active") val isActive: Boolean = false,
    @SerialName("is_restricted") val isRestricted: Boolean = false,
    @SerialName("volume_percent") val volumePercent: Int? = null,
    @SerialName("supports_volume") val supportsVolume: Boolean = true,
) {
    fun toDevice() = Device(id, name.ifBlank { "Spotify device" }, type, isActive, volumePercent, supportsVolume)
}

@Serializable
data class PlayerDto(
    val device: DeviceDto? = null,
    @SerialName("is_playing") val isPlaying: Boolean = false,
    @SerialName("progress_ms") val progressMs: Long = 0,
    @SerialName("shuffle_state") val shuffle: Boolean = false,
    @SerialName("repeat_state") val repeat: String = "off",
    val context: ContextDto? = null,
    val item: ItemDto? = null,
)

@Serializable data class DevicesDto(val devices: List<DeviceDto> = emptyList())
@Serializable data class QueueDto(@SerialName("currently_playing") val current: ItemDto? = null, val queue: List<ItemDto> = emptyList())
@Serializable data class HistoryItemDto(val track: ItemDto? = null, val context: ContextDto? = null)
@Serializable data class HistoryDto(val items: List<HistoryItemDto> = emptyList())
@Serializable data class SavedDto(val items: List<HistoryItemDto> = emptyList())
@Serializable data class UserDto(val id: String = "")

@Serializable
data class PlaylistDto(
    val name: String = "",
    val uri: String = "",
    val images: List<ImageDto>? = null,
    val owner: OwnerDto? = null,
)

@Serializable data class OwnerDto(@SerialName("display_name") val displayName: String? = null)
/** Spotify returns null entries here for playlists that were removed or made private. */
@Serializable data class PlaylistsDto(val items: List<PlaylistDto?> = emptyList())

@Serializable data class OffsetDto(val uri: String)

@Serializable
data class PlayBody(
    @SerialName("context_uri") val contextUri: String? = null,
    val uris: List<String>? = null,
    val offset: OffsetDto? = null,
    @SerialName("position_ms") val positionMs: Long? = null,
)

@Serializable data class TransferBody(@SerialName("device_ids") val deviceIds: List<String>, val play: Boolean)
@Serializable data class ErrorBodyDto(val status: Int = 0, val message: String = "", val reason: String = "")
@Serializable data class ErrorDto(val error: ErrorBodyDto? = null)
