import SwiftUI
import UniformTypeIdentifiers
import FaderCore

struct LibraryRootView: View {
    @EnvironmentObject private var app: AppState

    var body: some View {
        NavigationStack(path: $app.libraryPath) {
            LibraryHomeView()
                .navigationDestination(for: LibraryRoute.self) { route in
                    switch route {
                    case .queue:
                        QueueView()
                    case .folder(let id):
                        FolderView(folderID: id)
                    case .playlist(let id):
                        PlaylistView(playlistID: id)
                    case .remote:
                        RemoteLibraryView()
                    case .favorites:
                        FavoritesView()
                    }
                }
        }
    }
}

struct LibraryHomeView: View {
    @EnvironmentObject private var app: AppState
    @EnvironmentObject private var library: LibraryManager
    @EnvironmentObject private var player: FaderPlayer
    @EnvironmentObject private var remote: RemoteLibrary
    @EnvironmentObject private var favorites: MusicFavorites

    @State private var showFolderPicker = false
    @State private var showAudioPicker = false
    @State private var showPlaylistPicker = false
    @State private var showSettings = false
    @State private var showNewPlaylist = false
    @State private var newPlaylistName = ""
    @State private var renameTarget: FaderPlaylist?
    @State private var renameName = ""
    @State private var deleteTarget: FaderPlaylist?
    @State private var removeFolderTarget: FolderDescriptor?

    var body: some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 18) {
                HStack(spacing: 12) {
                    FaderMark(size: 40)
                    VStack(alignment: .leading, spacing: 2) {
                        Text("Library")
                            .font(.system(size: 28, weight: .bold, design: .rounded))
                            .foregroundStyle(FaderTheme.textPrimary)
                        Text("\(library.index.count) songs · \(library.folders.count) folders · \(app.playlistItems.count) playlists")
                            .font(.system(size: 12))
                            .foregroundStyle(FaderTheme.textSecondary)
                    }
                    Spacer()
                }
                .padding(.top, 4)

                FaderSectionHeader(title: "Music Folders", actionTitle: "Add") {
                    showFolderPicker = true
                }
                FaderCard {
                    if library.folders.isEmpty {
                        HStack(spacing: 11) {
                            Image(systemName: "folder.badge.plus")
                                .font(.system(size: 15, weight: .semibold))
                                .foregroundStyle(FaderTheme.accent)
                                .frame(width: 34, height: 34)
                                .background(FaderTheme.accent.opacity(0.11), in: RoundedRectangle(cornerRadius: 8))
                            VStack(alignment: .leading, spacing: 2) {
                                Text("No music folders")
                                    .font(.system(size: 14, weight: .medium))
                                    .foregroundStyle(FaderTheme.textPrimary)
                                Text("Use Add above to choose a folder from Files")
                                    .font(.system(size: 11))
                                    .foregroundStyle(FaderTheme.textSecondary)
                            }
                            Spacer()
                        }
                        .padding(.horizontal, 14)
                        .padding(.vertical, 11)
                    } else {
                        ForEach(Array(library.folders.enumerated()), id: \.element.id) { index, folder in
                            NavigationLink(value: LibraryRoute.folder(folder.id)) {
                                FolderRow(folder: folder,
                                          count: library.tracks(for: folder.id).count,
                                          progress: library.progress[folder.id])
                            }
                            .buttonStyle(.plain)
                            .contextMenu {
                                Button {
                                    Task {
                                        let tracks = await library.openFolder(folder.id, forceScan: true)
                                        app.showToast("Scanned \(tracks.count) songs.", symbol: "arrow.clockwise")
                                    }
                                } label: { Label("Scan Folder", systemImage: "arrow.clockwise") }
                                Button(role: .destructive) {
                                    removeFolderTarget = folder
                                } label: { Label("Remove from Library", systemImage: "folder.badge.minus") }
                            }
                            if index < library.folders.count - 1 { FaderDivider() }
                        }
                    }
                }

                FaderSectionHeader(title: "Network")
                FaderCard {
                    NavigationLink {
                        RemoteLibraryView()
                    } label: {
                        HomeRow(icon: "externaldrive.connected.to.line.below",
                                tint: remote.isConnected ? FaderTheme.accent : FaderTheme.accentDeep,
                                title: "NAS · WebDAV",
                                subtitle: remote.isConnected
                                    ? "\(remote.shareTitle) · \(remote.host)"
                                    : "Add a share — works from anywhere")
                    }
                    .buttonStyle(.plain)
                }

                FaderSectionHeader(title: "Library")
                FaderCard {
                    NavigationLink(value: LibraryRoute.favorites) {
                        HomeRow(icon: "heart.fill",
                                tint: FaderTheme.danger,
                                title: "Favorites",
                                subtitle: favorites.items.isEmpty ? "No favorites" : "\(favorites.items.count) songs",
                                badge: favorites.items.isEmpty ? nil : "\(favorites.items.count)")
                    }
                    .buttonStyle(.plain)

                    FaderDivider()

                    ForEach(Array(app.playlistItems.enumerated()), id: \.element.id) { index, playlist in
                        NavigationLink(value: LibraryRoute.playlist(playlist.id)) {
                            PlaylistRow(playlist: playlist,
                                        count: app.playlistTracks[playlist.id]?.count ?? playlist.trackPaths.count,
                                        missing: app.missingCount(for: playlist.id))
                        }
                        .buttonStyle(.plain)
                        .contextMenu {
                            Button {
                                renameTarget = playlist
                                renameName = playlist.name
                            } label: { Label("Rename", systemImage: "pencil") }
                            Button(role: .destructive) {
                                deleteTarget = playlist
                            } label: { Label("Delete Playlist", systemImage: "trash") }
                        }
                        if index < app.playlistItems.count - 1 { FaderDivider() }
                    }

                    if !app.playlistItems.isEmpty { FaderDivider() }

                    Button {
                        newPlaylistName = ""
                        showNewPlaylist = true
                    } label: {
                        HomeRow(icon: "music.note.list",
                                tint: FaderTheme.accent,
                                title: "New Playlist",
                                subtitle: app.playlistItems.isEmpty
                                    ? "Create your first playlist"
                                    : "Create another playlist")
                    }
                    .buttonStyle(.plain)

                    FaderDivider()

                    NavigationLink(value: LibraryRoute.queue) {
                        HomeRow(icon: "text.line.first.and.arrowtriangle.forward",
                                tint: FaderTheme.accent,
                                title: "Current Queue",
                                subtitle: player.queue.isEmpty ? "Empty" : "\(player.queue.count) songs",
                                badge: player.queue.isEmpty ? nil : "\(player.queue.count)")
                    }
                    .buttonStyle(.plain)
                }

                HStack(spacing: 6) {
                    Image(systemName: "iphone")
                    Text("Fader Stage 2 · \(FaderStorage.appVersion) · Build \(FaderStorage.build)")
                }
                .font(.system(size: 10, weight: .medium))
                .foregroundStyle(FaderTheme.textTertiary)
                .frame(maxWidth: .infinity)
                .padding(.top, 2)
                .padding(.bottom, 96)
            }
            .padding(.horizontal, 16)
        }
        .background(FaderTheme.background.ignoresSafeArea())
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                Menu {
                    Button { showFolderPicker = true } label: { Label("Add Music Folder", systemImage: "folder.badge.plus") }
                    Button { showAudioPicker = true } label: { Label("Add Audio Files", systemImage: "music.note") }
                    Button { showPlaylistPicker = true } label: { Label("Import Playlist", systemImage: "music.note.list") }
                    Button { newPlaylistName = ""; showNewPlaylist = true } label: { Label("New Playlist", systemImage: "plus") }
                } label: {
                    Image(systemName: "plus.circle.fill")
                        .font(.system(size: 20))
                        .foregroundStyle(FaderTheme.accent)
                }
                .accessibilityLabel("Add music")
            }
            ToolbarItem(placement: .topBarLeading) {
                Button { showSettings = true } label: {
                    Image(systemName: "gearshape")
                        .foregroundStyle(FaderTheme.textSecondary)
                }
                .accessibilityLabel("Settings")
            }
        }
        .fileImporter(isPresented: $showFolderPicker, allowedContentTypes: [.folder],
                      allowsMultipleSelection: true) { result in
            handleFolderResult(result)
        }
        .fileImporter(isPresented: $showAudioPicker, allowedContentTypes: [.audio],
                      allowsMultipleSelection: true) { result in
            handleAudioResult(result)
        }
        .fileImporter(isPresented: $showPlaylistPicker, allowedContentTypes: playlistTypes,
                      allowsMultipleSelection: true) { result in
            handlePlaylistResult(result)
        }
        .sheet(isPresented: $showSettings) {
            SettingsView()
        }
        .alert("New Playlist", isPresented: $showNewPlaylist) {
            TextField("Playlist name", text: $newPlaylistName)
            Button("Create") {
                if let playlist = app.createPlaylist(name: newPlaylistName) {
                    app.libraryPath = [.playlist(playlist.id)]
                }
                newPlaylistName = ""
            }
            Button("Cancel", role: .cancel) { newPlaylistName = "" }
        } message: {
            Text("Give your playlist a name.")
        }
        .alert("Rename Playlist", isPresented: Binding(
            get: { renameTarget != nil },
            set: { if !$0 { renameTarget = nil } }
        )) {
            TextField("Playlist name", text: $renameName)
            Button("Save") {
                if let target = renameTarget {
                    app.renamePlaylist(target.id, name: renameName)
                }
                renameTarget = nil
            }
            Button("Cancel", role: .cancel) { renameTarget = nil }
        }
        .alert("Delete Playlist?", isPresented: Binding(
            get: { deleteTarget != nil },
            set: { if !$0 { deleteTarget = nil } }
        ), presenting: deleteTarget) { target in
            Button("Delete", role: .destructive) {
                app.deletePlaylist(target.id)
                deleteTarget = nil
            }
            Button("Cancel", role: .cancel) { deleteTarget = nil }
        } message: { target in
            Text("\(target.name) will be removed. The audio files stay on your iPhone.")
        }
        .alert("Remove Folder?", isPresented: Binding(
            get: { removeFolderTarget != nil },
            set: { if !$0 { removeFolderTarget = nil } }
        ), presenting: removeFolderTarget) { folder in
            Button("Remove", role: .destructive) {
                app.removeFolder(folder.id)
                removeFolderTarget = nil
            }
            Button("Cancel", role: .cancel) { removeFolderTarget = nil }
        } message: { folder in
            Text("\(folder.name) will be removed from Fader. The files are not deleted.")
        }
    }

    private var playlistTypes: [UTType] {
        ["m3u", "m3u8", "pls", "xspf"].compactMap { UTType(filenameExtension: $0) }
    }

    private func handleFolderResult(_ result: Result<[URL], Error>) {
        switch result {
        case .success(let urls):
            Task { await app.addFolders(urls) }
        case .failure(let error):
            app.showToast(error.localizedDescription, symbol: "exclamationmark.triangle")
        }
    }

    private func handleAudioResult(_ result: Result<[URL], Error>) {
        switch result {
        case .success(let urls):
            Task { await app.importAudioFiles(urls) }
        case .failure(let error):
            app.showToast(error.localizedDescription, symbol: "exclamationmark.triangle")
        }
    }

    private func handlePlaylistResult(_ result: Result<[URL], Error>) {
        switch result {
        case .success(let urls):
            Task { await app.importPlaylistFiles(urls) }
        case .failure(let error):
            app.showToast(error.localizedDescription, symbol: "exclamationmark.triangle")
        }
    }
}

struct HomeRow: View {
    let icon: String
    var tint: Color = FaderTheme.accent
    let title: String
    let subtitle: String
    var badge: String?

    var body: some View {
        HStack(spacing: 11) {
            Image(systemName: icon)
                .font(.system(size: 15, weight: .semibold))
                .foregroundStyle(tint)
                .frame(width: 34, height: 34)
                .background(tint.opacity(0.11), in: RoundedRectangle(cornerRadius: 8))
            VStack(alignment: .leading, spacing: 2) {
                Text(title)
                    .font(.system(size: 14, weight: .medium))
                    .foregroundStyle(FaderTheme.textPrimary)
                Text(subtitle)
                    .font(.system(size: 11))
                    .foregroundStyle(FaderTheme.textSecondary)
            }
            Spacer()
            if let badge {
                CountBadge(count: Int(badge) ?? 0)
            }
            Image(systemName: "chevron.right")
                .font(.system(size: 11, weight: .semibold))
                .foregroundStyle(FaderTheme.textTertiary)
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 11)
        .contentShape(Rectangle())
    }
}

struct FolderRow: View {
    let folder: FolderDescriptor
    let count: Int
    let progress: ImportProgress?

    var body: some View {
        HStack(spacing: 11) {
            Image(systemName: "folder.fill")
                .font(.system(size: 15, weight: .semibold))
                .foregroundStyle(FaderTheme.accent)
                .frame(width: 34, height: 34)
                .background(FaderTheme.accent.opacity(0.11), in: RoundedRectangle(cornerRadius: 8))
            VStack(alignment: .leading, spacing: 2) {
                Text(folder.name)
                    .font(.system(size: 14, weight: .medium))
                    .foregroundStyle(FaderTheme.textPrimary)
                    .lineLimit(1)
                if let progress, progress.total > 0 {
                    Text("Indexing \(progress.completed) of \(progress.total)…")
                        .font(.system(size: 11))
                        .foregroundStyle(FaderTheme.accent)
                } else {
                    Text(count > 0 ? "\(count) songs" : "Tap to scan")
                        .font(.system(size: 11))
                        .foregroundStyle(FaderTheme.textSecondary)
                }
            }
            Spacer()
            if let progress, progress.total > 0 {
                ProgressView(value: progress.fraction)
                    .tint(FaderTheme.accent)
                    .frame(width: 44)
            } else {
                Image(systemName: "chevron.right")
                    .font(.system(size: 11, weight: .semibold))
                    .foregroundStyle(FaderTheme.textTertiary)
            }
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 11)
        .contentShape(Rectangle())
    }
}

struct PlaylistRow: View {
    let playlist: FaderPlaylist
    let count: Int
    let missing: Int

    var body: some View {
        HStack(spacing: 11) {
            Image(systemName: "music.note.list")
                .font(.system(size: 15, weight: .semibold))
                .foregroundStyle(FaderTheme.accentDeep)
                .frame(width: 34, height: 34)
                .background(FaderTheme.accentDeep.opacity(0.11), in: RoundedRectangle(cornerRadius: 8))
            VStack(alignment: .leading, spacing: 2) {
                Text(playlist.name)
                    .font(.system(size: 14, weight: .medium))
                    .foregroundStyle(FaderTheme.textPrimary)
                    .lineLimit(1)
                HStack(spacing: 5) {
                    Text("\(count) songs")
                    if missing > 0 {
                        Text("· \(missing) missing")
                            .foregroundStyle(FaderTheme.danger)
                    }
                }
                .font(.system(size: 11))
                .foregroundStyle(FaderTheme.textSecondary)
            }
            Spacer()
            Image(systemName: "chevron.right")
                .font(.system(size: 11, weight: .semibold))
                .foregroundStyle(FaderTheme.textTertiary)
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 11)
        .contentShape(Rectangle())
    }
}
