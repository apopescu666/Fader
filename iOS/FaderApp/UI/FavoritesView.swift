import SwiftUI
import FaderCore

struct FavoritesView: View {
    @EnvironmentObject private var app: AppState
    @EnvironmentObject private var favorites: MusicFavorites
    @EnvironmentObject private var player: FaderPlayer
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        Group {
            if favorites.items.isEmpty {
                EmptyStateView(symbol: "heart",
                               title: "No favorites yet",
                               message: "Tap the heart on a song, including NAS tracks, to keep it here.",
                               actionTitle: "Browse Library") { dismiss() }
                .frame(maxHeight: .infinity)
            } else {
                ScrollViewReader { proxy in
                List {
                    Section {
                        ForEach(Array(favorites.items.enumerated()), id: \.element.id) { index, favorite in
                            let track = favorite.track
                            TrackRow(
                                track: track,
                                isCurrent: player.currentTrack?.path == track.path,
                                isPlaying: player.isPlaying,
                                isFavorite: true,
                                onPlay: {
                                    app.playFavorite(at: index)
                                },
                                onAddToQueue: { app.addTrackToQueue(track) },
                                onGoTo: { app.selectedTab = .playing },
                                onFavorite: {
                                    favorites.remove(track.path)
                                    app.showToast("Removed from Favorites.", symbol: "heart")
                                }
                            )
                            .id(track.path)
                            .listRowBackground(FaderTheme.background)
                            .listRowInsets(EdgeInsets(top: 2, leading: 14, bottom: 2, trailing: 14))
                            .listRowSeparator(.hidden)
                        }
                        .onDelete { offsets in
                            let paths = Set(offsets.compactMap {
                                favorites.items.indices.contains($0) ? favorites.items[$0].path : nil
                            })
                            favorites.remove(paths)
                        }
                    } header: {
                        Text("\(favorites.items.count) favorites")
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
                .onAppear { scrollFocus(proxy) }
                .onChange(of: app.focusTrackPath) { _, _ in scrollFocus(proxy) }
                }
            }
        }
        .background(FaderTheme.background.ignoresSafeArea())
        .navigationTitle("Favorites")
        .navigationBarTitleDisplayMode(.large)
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                Menu {
                    Button { app.playFavorites(); app.selectedTab = .playing } label: {
                        Label("Play All", systemImage: "play.fill")
                    }
                    Button { app.addFavoritesToQueue() } label: {
                        Label("Add All to Queue", systemImage: "text.badge.plus")
                    }
                    Divider()
                    Button(role: .destructive) {
                        favorites.clear()
                    } label: { Label("Clear Favorites", systemImage: "heart.slash") }
                } label: {
                    Image(systemName: "ellipsis.circle")
                        .foregroundStyle(FaderTheme.textSecondary)
                }
                .accessibilityLabel("Favorites actions")
            }
        }
    }

    private func scrollFocus(_ proxy: ScrollViewProxy) {
        guard app.focusTrackPath == player.currentTrack?.path,
              let favorite = favorites.items.first(where: { $0.path == app.focusTrackPath }) else { return }
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.2) {
            withAnimation(.easeInOut(duration: 0.3)) {
                proxy.scrollTo(favorite.path, anchor: .center)
            }
        }
    }
}
