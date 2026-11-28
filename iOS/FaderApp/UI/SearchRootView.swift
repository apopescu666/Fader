import SwiftUI
import FaderCore

struct SearchRootView: View {
    @EnvironmentObject private var app: AppState
    @EnvironmentObject private var player: FaderPlayer
    @State private var query = ""
    @State private var showPlaylistPicker = false
    @State private var playlistTracks: [Track] = []

    private var results: [Track] {
        if query.trimmingCharacters(in: .whitespaces).isEmpty {
            return Array(app.library.index.prefix(40))
        }
        return app.search(query)
    }

    var body: some View {
        NavigationStack {
            Group {
                if results.isEmpty {
                    EmptyStateView(
                        symbol: query.isEmpty ? "magnifyingglass" : "music.note",
                        title: query.isEmpty ? "Search your music" : "No matches",
                        message: query.isEmpty
                            ? "Search titles, artists and albums across folders, Current Queue and playlists."
                            : "Try a different title, artist or album."
                    )
                    .frame(maxHeight: .infinity)
                } else {
                    List {
                        Section {
                            ForEach(results) { track in
                                TrackRow(
                                    track: track,
                                    isCurrent: player.currentTrack?.id == track.id,
                                    isPlaying: player.isPlaying,
                                    isFavorite: app.isFavorite(track),
                                    onPlay: {
                                        app.playTrack(track)
                                        app.selectedTab = .playing
                                    },
                                    onAddToQueue: { app.addTrackToQueue(track) },
                                    onAddToPlaylist: {
                                        playlistTracks = [track]
                                        showPlaylistPicker = true
                                    },
                                    onGoTo: { app.selectedTab = .playing },
                                    onFavorite: {
                                        app.toggleFavorite(track, folderName: "Search", folderURL: "search://")
                                    }
                                )
                                .listRowBackground(FaderTheme.background)
                                .listRowInsets(EdgeInsets(top: 2, leading: 16, bottom: 2, trailing: 16))
                                .listRowSeparator(.hidden)
                            }
                        } header: {
                            Text(query.isEmpty ? "All Songs · \(results.count) shown" : "\(results.count) results")
                                .font(.system(size: 11, weight: .semibold))
                                .foregroundStyle(FaderTheme.textTertiary)
                        }
                        Section {
                            Color.clear.frame(height: 10)
                                .listRowBackground(FaderTheme.background)
                        }
                    }
                    .listStyle(.plain)
                    .scrollContentBackground(.hidden)
                }
            }
            .background(FaderTheme.background.ignoresSafeArea())
            .navigationTitle("Search")
            .searchable(text: $query, placement: .navigationBarDrawer(displayMode: .always),
                        prompt: "Title, artist or album")
            .sheet(isPresented: $showPlaylistPicker) {
                PlaylistPickerSheet(tracks: playlistTracks)
            }
        }
    }
}
