package dev.inkframe

internal const val MUSIC_AUTOPLAY = "autoplay"

private data class RankedTrack(val id: String, val title: String, val relevance: Int)

internal fun relatedMusic(
    seed: MusicDetails,
    candidates: Map<String, MusicDetails>,
    excluded: Set<String>,
    recent: List<String>,
    favorites: Set<String>,
): List<String> {
    val lastPlayed = recent.withIndex().associate { (index, id) -> id to index }
    fun matches(left: String?, right: String?) = !left.isNullOrBlank() && left.equals(right, ignoreCase = true)
    fun relevance(track: MusicDetails): Int {
        val sameAlbumArtist = matches(seed.albumArtist ?: seed.artist, track.albumArtist ?: track.artist)
        return when {
            sameAlbumArtist && matches(seed.album, track.album) -> 3
            matches(seed.artist, track.artist) -> 2
            sameAlbumArtist -> 1
            else -> 0
        }
    }
    return candidates.asSequence()
        .filter { it.key !in excluded }
        .map { RankedTrack(it.key, it.value.title, relevance(it.value)) }
        .sortedWith(compareByDescending(RankedTrack::relevance)
            .thenByDescending { lastPlayed[it.id] ?: Int.MAX_VALUE }
            .thenByDescending { it.id in favorites }
            .thenBy(String.CASE_INSENSITIVE_ORDER, RankedTrack::title)
            .thenBy(RankedTrack::id))
        .map(RankedTrack::id)
        .toList()
}
