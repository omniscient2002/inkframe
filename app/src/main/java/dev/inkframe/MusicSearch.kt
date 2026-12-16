package dev.inkframe

internal enum class MusicSearchFilter(val label: String) {
    ALL("All"), TRACKS("Tracks"), ALBUMS("Albums"), ARTISTS("Artists"), PLAYLISTS("Playlists")
}

internal data class MusicSearchResults(
    val tracks: List<MusicTrack>,
    val albums: List<Pair<String, String>>,
    val artists: List<String>,
    val playlists: List<MusicPlaylist>,
) {
    fun count(filter: MusicSearchFilter): Int = when (filter) {
        MusicSearchFilter.ALL -> tracks.size + albums.size + artists.size + playlists.size
        MusicSearchFilter.TRACKS -> tracks.size
        MusicSearchFilter.ALBUMS -> albums.size
        MusicSearchFilter.ARTISTS -> artists.size
        MusicSearchFilter.PLAYLISTS -> playlists.size
    }
}

internal fun searchMusicLibrary(query: String, tracks: List<MusicTrack>, playlists: List<MusicPlaylist>): MusicSearchResults {
    val matches = ShelfSearch.query(query, matchPrefix = true)
    val results = tracks.filter { matches(it.searchText) }
        .sortedWith(compareByDescending<MusicTrack> { it.title.equals(query, ignoreCase = true) }
            .thenByDescending { matches(it.title) }
            .then(MusicTrackSort.TITLE.order))
    val albums = tracks.asSequence().filter { it.album != "Unknown album" }
        .map { it.album to it.albumArtist }.distinct()
        .filter { (album, artist) -> matches("$album $artist") }
        .sortedWith(compareBy<Pair<String, String>, String>(Comic.pageOrder) { it.first }.thenBy { it.second })
        .toList()
    val artists = tracks.asSequence().map(MusicTrack::artist).distinct()
        .filter { it != "Unknown artist" && matches(it) }
        .sortedWith(Comic.pageOrder).toList()
    val lists = playlists.filter { matches(it.searchText) }.sortedWith(compareBy(Comic.pageOrder, MusicPlaylist::name))
    return MusicSearchResults(results, albums, artists, lists)
}
