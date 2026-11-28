import SwiftUI
import FaderCore

struct PlaylistView: View {
    let playlistID: UUID
    @EnvironmentObject private var app: AppState
    @EnvironmentObject private var player: FaderPlayer
    @Environment(\.dismiss) private var dismiss

    @State private var searchText = ""
    @State private var selection = Set<UUID>()
    @State private var showRename = false
    @State private var renameName = ""
    @State private var showDelete = false
    @State private var missingToRemove = 0
    @State private var pendingMissingPaths: [String] = []
    @State private var showMissingConfirmation = false
    @State private var isLoading = true

    private var playlist: FaderPlaylist? {
        app.playlistItems.first { $0.id == playlistID }
    }
    private var tracks: [Track] { app.playlistTracks(for: playlistID) }
    private var visibleTracks: [Track] {
        searchText.trimmingCharacters(in: .whitespaces).isEmpty
            ? tracks
            : FaderSearch.filter(tracks, query: searchText)
    }
    private var selectedTracks: [Track] { tracks.filter { selection.contains($0.id) } }
    private var isPlayerInPlaylist: Bool {
        player.source.kind == .playlist && player.source.identifier == playlistID.uuidString
    }
    private var currentID: UUID? { isPlayerInPlaylist ? player.currentTrack?.id : nil }
    private var missing: Int { app.missingCount(for: playlistID) }

    var body: some View {
        Group {
            if let playlist {
                list(playlist)
            } else {
                EmptyStateView(symbol: "music.note.list",
                               title: "Playlist unavailable",
                               message: "This playlist was removed.",
                               actionTitle: "Back") { dismiss() }
            }
        }
        .background(FaderTheme.background.ignoresSafeArea())
        .navigationTitle(playlist?.name ?? "Playlist")
        .navigationBarTitleDisplayMode(.large)
        .searchable(text: $searchText, placement: .navigationBarDrawer(displayMode: .always),
                    prompt: "Search this playlist")
        .task(id: playlistID) {
            await app.loadPlaylistTracks(playlistID)
            isLoading = false
        }
        .refreshable {
            await app.loadPlaylistTracks(playlistID)
        }
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) { EditButton() }
            ToolbarItem(placement: .topBarTrailing) { menu }
        }
        .alert("Rename Playlist", isPresented: $showRename) {
            TextField("Playlist name", text: $renameName)
            Button("Save") {
                app.renamePlaylist(playlistID, name: renameName)
            }
            Button("Cancel", role: .cancel) {}
        }
        .alert("Delete Playlist?", isPresented: $showDelete) {
            Button("Delete", role: .destructive) {
                app.deletePlaylist(playlistID)
                dismiss()
            }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text("The audio files stay on your iPhone.")
        }
        .alert("Remove Missing Songs?", isPresented: $showMissingConfirmation) {
            Button("Remove \(missingToRemove)", role: .destructive) {
                app.removePlaylistTracks(playlistID, paths: Set(pendingMissingPaths))
                pendingMissingPaths = []
            }
            Button("Cancel", role: .cancel) { pendingMissingPaths = [] }
        } message: {
            Text("These files are no longer reachable. Removing them updates this playlist only.")
        }
    }

    private func list(_ playlist: FaderPlaylist) -> some View {
        ScrollViewReader { proxy in
        List(selection: $selection) {
            if missing > 0 {
                Section {
                    HStack(spacing: 9) {
                        Image(systemName: "exclamationmark.triangle.fill")
                            .foregroundStyle(FaderTheme.danger)
                        VStack(alignment: .leading, spacing: 2) {
                            Text("\(missing) missing song\(missing == 1 ? "" : "s")")
                                .font(.system(size: 12, weight: .semibold))
                                .foregroundStyle(FaderTheme.textPrimary)
                            Text("The files may be unavailable in Files.")
                                .font(.system(size: 10))
                                .foregroundStyle(FaderTheme.textSecondary)
                        }
                        Spacer()
                        Button("Review") {
                            Task { await reviewMissing() }
                        }
                        .font(.system(size: 11, weight: .semibold))
                        .foregroundStyle(FaderTheme.danger)
                    }
                    .listRowBackground(FaderTheme.danger.opacity(0.08))
                }
            }
            if isLoading {
                Section {
                    HStack {
                        ProgressView()
                        Text("Loading songs…")
                            .font(.system(size: 12))
                            .foregroundStyle(FaderTheme.textSecondary)
                    }
                    .listRowBackground(FaderTheme.background)
                }
            }
            Section {
                if tracks.isEmpty, !isLoading {
                    EmptyStateView(symbol: "music.note",
                                   title: playlist.trackPaths.isEmpty ? "Playlist is empty" : "No playable songs",
                                   message: playlist.trackPaths.isEmpty
                                        ? "Add songs from a folder, queue or search result."
                                        : "The files may be missing. Use Review to update the playlist.")
                    .listRowBackground(FaderTheme.background)
                } else if visibleTracks.isEmpty, !searchText.isEmpty {
                    EmptyStateView(symbol: "magnifyingglass",
                                   title: "No matches",
                                   message: "Try another title, artist or album.")
                    .listRowBackground(FaderTheme.background)
                } else {
                    ForEach(visibleTracks) { track in
                        TrackRow(
                            track: track,
                            isCurrent: currentID == track.id,
                            isPlaying: player.isPlaying,
                            isFavorite: app.isFavorite(track),
                            onPlay: { play(track) },
                            onAddToQueue: { app.addTrackToQueue(track) },
                            onGoTo: { app.selectedTab = .playing },
                            onRemove: { remove([track]) },
                            onFavorite: {
                                app.toggleFavorite(track,
                                                   folderName: playlist.name,
                                                   folderURL: "playlist://\(playlist.id.uuidString)")
                            }
                        )
                        .tag(track.id)
                        .id(track.id)
                        .listRowBackground(FaderTheme.background)
                        .listRowInsets(EdgeInsets(top: 2, leading: 14, bottom: 2, trailing: 14))
                        .listRowSeparator(.hidden)
                        .swipeActions(edge: .trailing, allowsFullSwipe: true) {
                            Button(role: .destructive) {
                                remove([track])
                            } label: { Label("Remove", systemImage: "minus.circle") }
                            Button {
                                app.addTrackToQueue(track)
                            } label: { Label("Queue", systemImage: "text.badge.plus") }
                                .tint(FaderTheme.accent)
                        }
                    }
                    .onMove(perform: move)
                    .onDelete(perform: delete)
                }
            } header: {
                HStack {
                    Text("\(tracks.count) playable · \(playlist.trackPaths.count) total")
                        .font(.system(size: 11, weight: .semibold))
                        .foregroundStyle(FaderTheme.textTertiary)
                    Spacer()
                }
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

    private func scrollFocus(_ proxy: ScrollViewProxy) {
        guard app.focusTrackPath == player.currentTrack?.path,
              isPlayerInPlaylist, let id = currentID else { return }
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.2) {
            withAnimation(.easeInOut(duration: 0.3)) {
                proxy.scrollTo(id, anchor: .center)
            }
        }
    }

    private var menu: some View {
        Menu {
            Button { playAll() } label: { Label("Play All", systemImage: "play.fill") }
            Button { shuffleAll() } label: { Label("Shuffle Playlist", systemImage: "shuffle") }
            Divider()
            if !selection.isEmpty {
                Button {
                    app.addToQueue(selectedTracks)
                    selection.removeAll()
                } label: { Label("Add \(selection.count) Selected to Queue", systemImage: "text.badge.plus") }
                Button(role: .destructive) {
                    remove(selectedTracks)
                } label: { Label("Remove Selected from Playlist", systemImage: "minus.circle") }
                Divider()
            }
            Button {
                app.addToQueue(tracks)
            } label: { Label("Add All to Queue", systemImage: "text.badge.plus") }
            Button {
                Task { await reviewMissing() }
            } label: { Label("Refresh Missing Files", systemImage: "arrow.clockwise") }
            Divider()
            Button {
                renameName = playlist?.name ?? ""
                showRename = true
            } label: { Label("Rename", systemImage: "pencil") }
            Button(role: .destructive) {
                showDelete = true
            } label: { Label("Delete Playlist", systemImage: "trash") }
        } label: {
            Image(systemName: "ellipsis.circle")
                .foregroundStyle(FaderTheme.textSecondary)
        }
        .accessibilityLabel("Playlist actions")
    }

    private func play(_ track: Track) {
        guard let index = tracks.firstIndex(where: { $0.path == track.path }) else { return }
        if isPlayerInPlaylist, player.currentTrack?.id == track.id, player.isPlaying {
            player.pause()
            return
        }
        guard let playlist = app.playlistItems.first(where: { $0.id == playlistID }) else { return }
        Task {
            await app.playPlaylist(playlist, startAt: index)
        }
    }

    private func playAll() {
        guard !tracks.isEmpty, let playlist else { return }
        player.shuffle = false
        Task {
            await app.playPlaylist(playlist, startAt: 0)
            app.selectedTab = .playing
        }
    }

    private func shuffleAll() {
        guard !tracks.isEmpty, let playlist else { return }
        player.shuffle = true
        Task {
            await app.playPlaylist(playlist, startAt: Int.random(in: 0..<tracks.count))
            app.selectedTab = .playing
        }
    }

    private func remove(_ selected: [Track]) {
        guard !selected.isEmpty else { return }
        let paths = Set(selected.map(\.normalizedPath))
        app.removePlaylistTracks(playlistID, paths: paths)
        selection.subtract(selected.map(\.id))
        app.showToast("Removed from playlist.", symbol: "minus.circle")
    }

    private func move(from source: IndexSet, to destination: Int) {
        guard searchText.trimmingCharacters(in: .whitespaces).isEmpty else {
            app.showToast("Clear search to reorder this playlist.", symbol: "magnifyingglass")
            return
        }
        app.movePlaylistTracks(playlistID, from: source, to: destination)
    }

    private func delete(at offsets: IndexSet) {
        let tracksToRemove = offsets.compactMap { visibleTracks.indices.contains($0) ? visibleTracks[$0] : nil }
        remove(tracksToRemove)
    }

    private func reviewMissing() async {
        guard let playlist else { return }
        let resolution = await app.resolvePlaylist(playlist)
        guard !resolution.missingPaths.isEmpty else {
            app.showToast("No missing files.", symbol: "checkmark.circle")
            return
        }
        pendingMissingPaths = resolution.missingPaths
        missingToRemove = resolution.missingPaths.count
        showMissingConfirmation = true
    }
}
