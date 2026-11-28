import SwiftUI
import FaderCore

struct QueueView: View {
    @EnvironmentObject private var app: AppState
    @EnvironmentObject private var player: FaderPlayer
    @Environment(\.dismiss) private var dismiss

    @State private var searchText = ""
    @State private var selection = Set<UUID>()
    @State private var showPlaylistPicker = false
    @State private var playlistTracks: [Track] = []
    @State private var showClearConfirmation = false

    private var visibleTracks: [Track] {
        searchText.trimmingCharacters(in: .whitespaces).isEmpty
            ? player.queue
            : FaderSearch.filter(player.queue, query: searchText)
    }
    private var selectedTracks: [Track] {
        player.queue.filter { selection.contains($0.id) }
    }
    private var queueIsPlaying: Bool {
        !player.isFolderPlayback && !player.isOpenedFromFiles
    }

    var body: some View {
        Group {
            if player.queue.isEmpty {
                EmptyStateView(
                    symbol: "text.line.first.and.arrowtriangle.forward",
                    title: "Current Queue is empty",
                    message: "Add songs from a folder, search result or playlist. The queue is saved between launches.",
                    actionTitle: "Browse Library"
                ) { dismiss() }
                .frame(maxHeight: .infinity)
                .background(FaderTheme.background)
            } else {
                list
            }
        }
        .navigationTitle("Current Queue")
        .navigationBarTitleDisplayMode(.large)
        .searchable(text: $searchText, placement: .navigationBarDrawer(displayMode: .always),
                    prompt: "Search this queue")
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                EditButton()
            }
            ToolbarItem(placement: .topBarTrailing) {
                menu
            }
        }
        .sheet(isPresented: $showPlaylistPicker) {
            PlaylistPickerSheet(tracks: playlistTracks)
        }
        .alert("Clear Current Queue?", isPresented: $showClearConfirmation) {
            Button("Clear", role: .destructive) {
                player.clearQueue()
                selection.removeAll()
                app.showToast("Queue cleared.", symbol: "trash")
            }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text("Playlists and folder files are not affected.")
        }
    }

    private var list: some View {
        ScrollViewReader { proxy in
        List(selection: $selection) {
            if player.isFolderPlayback {
                Section {
                    HStack(alignment: .top, spacing: 8) {
                        Image(systemName: "folder.fill")
                            .foregroundStyle(FaderTheme.accent)
                        Text("Playing from folder “\(player.source.name)”. This queue is saved and will be used when you return to it.")
                            .font(.system(size: 12))
                            .foregroundStyle(FaderTheme.textSecondary)
                    }
                    .listRowBackground(FaderTheme.accent.opacity(0.08))
                }
            }
            Section {
                ForEach(visibleTracks) { track in
                    TrackRow(
                        track: track,
                        isCurrent: queueIsPlaying && currentID == track.id,
                        isPlaying: player.isPlaying,
                        isFavorite: app.isFavorite(track),
                        onPlay: { play(track) },
                        onAddToPlaylist: {
                            playlistTracks = selection.contains(track.id) ? selectedTracks : [track]
                            showPlaylistPicker = true
                        },
                        onGoTo: { app.selectedTab = .playing },
                        onRemove: { remove(track) },
                        onFavorite: {
                            app.toggleFavorite(track,
                                               folderName: player.source.name.isEmpty ? "Queue" : player.source.name,
                                               folderURL: player.source.identifier)
                        }
                    )
                    .tag(track.id)
                    .id(track.id)
                    .listRowBackground(FaderTheme.background)
                    .listRowInsets(EdgeInsets(top: 2, leading: 14, bottom: 2, trailing: 14))
                    .listRowSeparator(.hidden)
                    .swipeActions(edge: .trailing, allowsFullSwipe: true) {
                        Button(role: .destructive) {
                            remove(track)
                        } label: { Label("Remove", systemImage: "minus.circle") }
                        Button {
                            playlistTracks = [track]
                            showPlaylistPicker = true
                        } label: { Label("Playlist", systemImage: "music.note.list") }
                            .tint(FaderTheme.accent)
                    }
                }
                .onMove(perform: move)
                .onDelete(perform: delete)
            } header: {
                HStack {
                    Text("\(player.queue.count) songs · \(formatDuration(player.queue.totalDuration))")
                        .font(.system(size: 11, weight: .semibold))
                        .foregroundStyle(FaderTheme.textTertiary)
                    Spacer()
                    if !searchText.isEmpty {
                        Text("\(visibleTracks.count) shown")
                            .font(.system(size: 10))
                            .foregroundStyle(FaderTheme.textTertiary)
                    }
                }
            }
            Section {
                Color.clear.frame(height: 10)
                    .listRowBackground(FaderTheme.background)
            }
        }
        .listStyle(.plain)
        .scrollContentBackground(.hidden)
        .background(FaderTheme.background)
        .onAppear { scrollFocus(proxy) }
        .onChange(of: app.focusTrackPath) { _, _ in scrollFocus(proxy) }
        }
    }

    private func scrollFocus(_ proxy: ScrollViewProxy) {
        guard app.focusTrackPath == player.currentTrack?.path,
              queueIsPlaying, let id = currentID else { return }
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.2) {
            withAnimation(.easeInOut(duration: 0.3)) {
                proxy.scrollTo(id, anchor: .center)
            }
        }
    }

    private var menu: some View {
        Menu {
            Button { playAll() } label: { Label("Play Queue", systemImage: "play.fill") }
            Button { shuffleAll() } label: { Label("Shuffle Queue", systemImage: "shuffle") }
            Divider()
            if !selection.isEmpty {
                Button {
                    playlistTracks = selectedTracks
                    showPlaylistPicker = true
                } label: { Label("Add \(selection.count) Selected to Playlist", systemImage: "music.note.list") }
                Divider()
            }
            Button {
                playlistTracks = selection.isEmpty ? player.queue : selectedTracks
                showPlaylistPicker = true
            } label: { Label("Add to Playlist", systemImage: "music.note.list") }
            Button {
                showClearConfirmation = true
            } label: { Label("Clear Queue", systemImage: "trash") }
        } label: {
            Image(systemName: "ellipsis.circle")
                .foregroundStyle(FaderTheme.textSecondary)
        }
        .accessibilityLabel("Queue actions")
    }

    private var currentID: UUID? {
        guard queueIsPlaying else { return nil }
        return player.currentTrack?.id
    }

    private func play(_ track: Track) {
        guard let index = player.queue.firstIndex(where: { $0.id == track.id }) else { return }
        if queueIsPlaying, currentID == track.id, player.isPlaying {
            player.pause()
            return
        }
        player.playQueue(index: index)
        app.presentation = .music
    }

    private func remove(_ track: Track) {
        guard let index = player.queue.firstIndex(where: { $0.path == track.path }) else { return }
        player.removeQueue(at: [index])
        selection.remove(track.id)
        app.showToast("Removed from queue.", symbol: "minus.circle")
    }

    private func move(from source: IndexSet, to destination: Int) {
        guard searchText.trimmingCharacters(in: .whitespaces).isEmpty else {
            app.showToast("Clear search to reorder the queue.", symbol: "magnifyingglass")
            return
        }
        player.moveQueue(from: source, to: destination)
    }

    private func delete(at offsets: IndexSet) {
        let tracks = visibleTracks
        let ids = offsets.compactMap { tracks.indices.contains($0) ? tracks[$0].id : nil }
        let paths = Set(tracks.filter { ids.contains($0.id) }.map(\.path))
        let indexes = Set(player.queue.enumerated().filter { paths.contains($0.element.path) }.map(\.offset))
        player.removeQueue(at: indexes)
        selection.subtract(ids)
    }

    private func playAll() {
        guard !player.queue.isEmpty else { return }
        player.shuffle = false
        player.playQueue(index: 0)
        app.presentation = .music
        app.selectedTab = .playing
    }

    private func shuffleAll() {
        guard !player.queue.isEmpty else { return }
        player.shuffle = true
        player.playQueue(index: Int.random(in: 0..<player.queue.count))
        app.presentation = .music
        app.selectedTab = .playing
    }

    private func formatDuration(_ seconds: Double) -> String {
        let total = Int(seconds.rounded())
        let hours = total / 3600
        let minutes = (total % 3600) / 60
        return hours > 0 ? "\(hours) hr \(minutes) min" : "\(minutes) min"
    }
}
