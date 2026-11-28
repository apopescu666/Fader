import SwiftUI
import FaderCore

struct FolderView: View {
    let folderID: UUID
    @EnvironmentObject private var app: AppState
    @EnvironmentObject private var library: LibraryManager
    @EnvironmentObject private var player: FaderPlayer
    @Environment(\.dismiss) private var dismiss

    @State private var searchText = ""
    @State private var selection = Set<UUID>()
    @State private var showPlaylistPicker = false
    @State private var playlistTracks: [Track] = []
    @State private var pendingRescan: RescanOutcome?
    @State private var showRemoveConfirmation = false
    @State private var scanError: String?
    @State private var isRefreshing = false

    private var folder: FolderDescriptor? { library.folder(for: folderID) }
    private var allTracks: [Track] { library.tracks(for: folderID) }
    private var visibleTracks: [Track] {
        searchText.trimmingCharacters(in: .whitespaces).isEmpty
            ? allTracks
            : FaderSearch.filter(allTracks, query: searchText)
    }
    private var selectedTracks: [Track] { allTracks.filter { selection.contains($0.id) } }
    private var currentID: UUID? {
        player.currentTrack?.id
    }
    private var isPlayerInThisFolder: Bool {
        player.source.identifier == folderID.uuidString && player.source.kind == .folder
    }

    var body: some View {
        Group {
            if folder == nil {
                EmptyStateView(symbol: "folder.badge.questionmark",
                               title: "Folder unavailable",
                               message: "This folder bookmark is no longer accessible. Add it again from Files.",
                               actionTitle: "Back") { dismiss() }
            } else {
                content
            }
        }
        .background(FaderTheme.background.ignoresSafeArea())
        .navigationTitle(folder?.name ?? "Folder")
        .navigationBarTitleDisplayMode(.large)
        .searchable(text: $searchText, placement: .navigationBarDrawer(displayMode: .always),
                    prompt: "Search this folder")
        .task(id: folderID) {
            await load()
        }
        .refreshable {
            await smartRefresh()
        }
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                EditButton()
                    .disabled(allTracks.isEmpty)
            }
            ToolbarItem(placement: .topBarTrailing) {
                menu
            }
        }
        .sheet(isPresented: $showPlaylistPicker) {
            PlaylistPickerSheet(tracks: playlistTracks)
        }
        .alert("Reduce Folder Cache?", isPresented: Binding(
            get: { pendingRescan != nil },
            set: { if !$0 { pendingRescan = nil } }
        ), presenting: pendingRescan) { outcome in
            Button("Rescan", role: .destructive) {
                Task {
                    do {
                        let applied = try await library.fullRescan(folderID, confirmReduction: true)
                        app.showToast("Rescan complete: \(applied.tracks.count) songs.", symbol: "arrow.clockwise")
                    } catch {
                        scanError = error.localizedDescription
                    }
                    pendingRescan = nil
                }
            }
            Button("Cancel", role: .cancel) { pendingRescan = nil }
        } message: { outcome in
            Text("The folder now has \(outcome.tracks.count) songs, down from \(outcome.previousCount). \(outcome.missing) song(s) would be removed from Fader's cache. Audio files stay untouched.")
        }
        .alert("Remove Folder?", isPresented: $showRemoveConfirmation) {
            Button("Remove", role: .destructive) {
                app.removeFolder(folderID)
                dismiss()
            }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text("This only removes the folder from Fader. The files stay on your iPhone.")
        }
    }

    private var content: some View {
        ScrollViewReader { proxy in
        List(selection: $selection) {
            if let error = scanError ?? library.errors[folderID] {
                Section {
                    HStack(alignment: .top, spacing: 8) {
                        Image(systemName: "exclamationmark.triangle.fill")
                            .foregroundStyle(FaderTheme.danger)
                        Text(error)
                            .font(.system(size: 12))
                            .foregroundStyle(FaderTheme.textSecondary)
                    }
                    .listRowBackground(FaderTheme.danger.opacity(0.08))
                }
            }
            if let progress = library.progress[folderID], progress.total > 0 {
                Section {
                    VStack(alignment: .leading, spacing: 6) {
                        Text("Indexing folder…")
                            .font(.system(size: 12, weight: .medium))
                            .foregroundStyle(FaderTheme.accent)
                        ProgressView(value: progress.fraction)
                            .tint(FaderTheme.accent)
                        Text("\(progress.completed) of \(progress.total) songs")
                            .font(.system(size: 10))
                            .foregroundStyle(FaderTheme.textTertiary)
                    }
                    .listRowBackground(FaderTheme.background)
                }
            }
            Section {
                if allTracks.isEmpty {
                    EmptyStateView(symbol: "waveform",
                                   title: "No songs yet",
                                   message: "Pull to refresh or tap Scan to index this folder.",
                                   actionTitle: "Scan Folder") {
                        Task { await rescan() }
                    }
                    .listRowBackground(FaderTheme.background)
                } else if visibleTracks.isEmpty {
                    EmptyStateView(symbol: "magnifyingglass",
                                   title: "No matches",
                                   message: "Try another title, artist or album.")
                    .listRowBackground(FaderTheme.background)
                } else {
                    ForEach(visibleTracks) { track in
                        TrackRow(
                            track: track,
                            isCurrent: currentID == track.id && isPlayerInThisFolder,
                            isPlaying: player.isPlaying,
                            isFavorite: app.isFavorite(track),
                            onPlay: { play(track) },
                            onAddToQueue: { app.addTrackToQueue(track) },
                            onAddToPlaylist: {
                                playlistTracks = selection.contains(track.id) ? selectedTracks : [track]
                                showPlaylistPicker = true
                            },
                            onGoTo: { app.selectedTab = .playing },
                            onFavorite: {
                                app.toggleFavorite(track,
                                                   folderName: folder?.name ?? "Folder",
                                                   folderURL: folderID.uuidString)
                            }
                        )
                        .tag(track.id)
                        .id(track.id)
                        .listRowBackground(FaderTheme.background)
                        .listRowInsets(EdgeInsets(top: 2, leading: 14, bottom: 2, trailing: 14))
                        .listRowSeparator(.hidden)
                    }
                }
            } header: {
                HStack {
                    Text("\(allTracks.count) songs")
                        .font(.system(size: 11, weight: .semibold))
                        .foregroundStyle(FaderTheme.textTertiary)
                    Spacer()
                    if isRefreshing {
                        ProgressView().controlSize(.small)
                    }
                }
            }
            Section {
                Color.clear
                    .frame(height: 8)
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
              isPlayerInThisFolder, let id = currentID else { return }
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.2) {
            withAnimation(.easeInOut(duration: 0.3)) {
                proxy.scrollTo(id, anchor: .center)
            }
        }
    }

    private var menu: some View {
        Menu {
            Button { playAll() } label: { Label("Play All", systemImage: "play.fill") }
            Button { shuffleAll() } label: { Label("Shuffle All", systemImage: "shuffle") }
            Divider()
            if !selection.isEmpty {
                Button {
                    app.addToQueue(selectedTracks)
                    selection.removeAll()
                } label: {
                    Label("Add \(selection.count) Selected to Queue", systemImage: "text.badge.plus")
                }
                Button {
                    playlistTracks = selectedTracks
                    showPlaylistPicker = true
                } label: {
                    Label("Add Selected to Playlist", systemImage: "music.note.list")
                }
                Divider()
            }
            Button {
                app.addToQueue(allTracks)
            } label: { Label("Add All to Queue", systemImage: "text.badge.plus") }
            Button {
                playlistTracks = selection.isEmpty ? allTracks : selectedTracks
                showPlaylistPicker = true
            } label: { Label("Add to Playlist", systemImage: "music.note.list") }
            Divider()
            Button {
                Task { await smartRefresh() }
            } label: { Label("Smart Refresh", systemImage: "arrow.triangle.2.circlepath") }
            Button {
                Task { await rescan() }
            } label: { Label("Full Rescan", systemImage: "arrow.clockwise") }
            Divider()
            Button(role: .destructive) {
                showRemoveConfirmation = true
            } label: { Label("Remove from Library", systemImage: "folder.badge.minus") }
        } label: {
            Image(systemName: "ellipsis.circle")
                .foregroundStyle(FaderTheme.textSecondary)
        }
        .accessibilityLabel("Folder actions")
    }

    private func load() async {
        guard folder != nil else { return }
        let tracks = await library.openFolder(folderID)
        if tracks.isEmpty, let error = library.errors[folderID] { scanError = error }
        else { scanError = nil }
    }

    private func play(_ track: Track) {
        if isPlayerInThisFolder, currentID == track.id, player.isPlaying {
            player.pause()
            return
        }
        guard let index = allTracks.firstIndex(where: { $0.id == track.id }) else { return }
        player.playFolder(tracks: allTracks, index: index,
                          source: PlaybackSource(kind: .folder, name: folder?.name ?? "Folder",
                                                 identifier: folderID.uuidString))
        app.presentation = .music
    }

    private func playAll() {
        guard !allTracks.isEmpty else { return }
        player.shuffle = false
        player.playFolder(tracks: allTracks, index: 0,
                          source: PlaybackSource(kind: .folder, name: folder?.name ?? "Folder",
                                                 identifier: folderID.uuidString))
        app.presentation = .music
        app.selectedTab = .playing
    }

    private func shuffleAll() {
        guard !allTracks.isEmpty else { return }
        player.shuffle = true
        player.playFolder(tracks: allTracks, index: Int.random(in: 0..<allTracks.count),
                          source: PlaybackSource(kind: .folder, name: folder?.name ?? "Folder",
                                                 identifier: folderID.uuidString))
        app.presentation = .music
        app.selectedTab = .playing
    }

    private func smartRefresh() async {
        isRefreshing = true
        defer { isRefreshing = false }
        do {
            let summary = try await library.smartRefresh(folderID)
            scanError = nil
            app.showToast("Refresh: \(summary.added) new, \(summary.updated) updated, \(summary.unchanged) unchanged.",
                          symbol: "checkmark.circle")
        } catch {
            scanError = error.localizedDescription
            app.showToast(error.localizedDescription, symbol: "exclamationmark.triangle")
        }
    }

    private func rescan() async {
        guard folder != nil else { return }
        do {
            let outcome = try await library.fullRescan(folderID)
            if outcome.needsConfirmation {
                pendingRescan = outcome
            } else {
                scanError = nil
                app.showToast("Rescan complete: \(outcome.tracks.count) songs.", symbol: "arrow.clockwise")
            }
        } catch {
            scanError = error.localizedDescription
            app.showToast(error.localizedDescription, symbol: "exclamationmark.triangle")
        }
    }
}
