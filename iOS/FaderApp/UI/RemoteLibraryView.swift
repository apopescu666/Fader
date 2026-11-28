import SwiftUI
import UIKit
import UniformTypeIdentifiers
import FaderCore

struct RemoteLibraryView: View {
    @EnvironmentObject private var app: AppState
    @EnvironmentObject private var remote: RemoteLibrary
    @EnvironmentObject private var player: FaderPlayer

    @State private var url = ""
    @State private var username = ""
    @State private var password = ""
    @State private var searchText = ""
    @State private var connecting = false
    @State private var showPlaylistPicker = false
    @State private var playlistTracks: [Track] = []
    @State private var selection: Set<String> = []
    @Environment(\.editMode) private var editMode

    private var filteredTracks: [Track] {
        let q = FaderSearch.fold(searchText)
        guard !q.isEmpty else { return remote.tracks }
        return remote.tracks.filter {
            FaderSearch.fold($0.title + " " + $0.artist).contains(q)
        }
    }

    private var visibleTracks: [Track] { filteredTracks }

    var body: some View {
        Group {
            if remote.isConnected {
                ScrollViewReader { proxy in
                    browser(proxy: proxy)
                }
            } else {
                connectForm
            }
        }
        .background(FaderTheme.background.ignoresSafeArea())
        .navigationTitle(remote.isConnected ? "NAS" : "Add NAS")
        .navigationBarTitleDisplayMode(.inline)
        .onAppear {
            if url.isEmpty { url = remote.savedURL }
            if username.isEmpty { username = remote.savedUsername }
        }
        .onChange(of: remote.currentURL) { _, _ in
            selection.removeAll()
        }
        .task(id: "\(remote.currentURL?.absoluteString ?? "")|\(filteredTracks.count)|\(searchText)") {
            remote.setMetadataScope(visibleTracks.map(\.path))
        }
        .sheet(isPresented: $showPlaylistPicker) {
            PlaylistPickerSheet(tracks: playlistTracks)
        }
    }

    private var selectedTracks: [Track] {
        remote.tracks.filter { selection.contains($0.path) }
    }

    // MARK: - Connect

    private var connectForm: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                HStack(spacing: 12) {
                    Image(systemName: "externaldrive.connected.to.line.below")
                        .font(.system(size: 25, weight: .semibold))
                        .foregroundStyle(FaderTheme.accent)
                        .frame(width: 52, height: 52)
                        .background(FaderTheme.accent.opacity(0.11), in: RoundedRectangle(cornerRadius: 14))
                    VStack(alignment: .leading, spacing: 3) {
                        Text("Add a NAS")
                            .font(.system(size: 23, weight: .bold, design: .rounded))
                            .foregroundStyle(FaderTheme.textPrimary)
                        Text("WebDAV over HTTPS · anywhere, home or mobile data")
                            .font(.system(size: 11))
                            .foregroundStyle(FaderTheme.textSecondary)
                    }
                }
                .padding(.top, 8)

                FaderCard {
                    VStack(alignment: .leading, spacing: 12) {
                        field("Server URL", text: $url, prompt: "https://nas.example.com/music/",
                              keyboard: .URL, secure: false)
                        field("Username", text: $username, prompt: "NAS username",
                              keyboard: .default, secure: false)
                        field("Password", text: $password, prompt: "NAS password",
                              keyboard: .default, secure: true)
                    }
                    .padding(14)
                }

                if let error = remote.errorMessage {
                    Label(error, systemImage: "exclamationmark.triangle.fill")
                        .font(.system(size: 11))
                        .foregroundStyle(FaderTheme.danger)
                        .padding(.horizontal, 4)
                }

                Button {
                    connect()
                } label: {
                    HStack {
                        if connecting || remote.isLoading {
                            ProgressView().controlSize(.small).tint(.white)
                        }
                        Text(connecting || remote.isLoading ? "Connecting…" : "Connect to NAS")
                    }
                }
                .buttonStyle(FaderPrimaryButtonStyle())
                .frame(maxWidth: .infinity)
                .disabled(connecting || remote.isLoading || url.trimmingCharacters(in: .whitespaces).isEmpty)
                .padding(.top, 2)

                Label("Credentials are stored in the iOS Keychain. Only HTTPS URLs are accepted.",
                      systemImage: "lock.shield")
                    .font(.system(size: 10))
                    .foregroundStyle(FaderTheme.textTertiary)
                    .padding(.horizontal, 4)

                if !remote.savedURL.isEmpty {
                    Text("Last share: \(remote.savedURL)")
                        .font(.system(size: 10))
                        .foregroundStyle(FaderTheme.textTertiary)
                        .padding(.horizontal, 4)
                }
            }
            .padding(.horizontal, 16)
            .padding(.bottom, 40)
        }
    }

    private func field(_ label: String, text: Binding<String>, prompt: String,
                       keyboard: UIKeyboardType, secure: Bool) -> some View {
        VStack(alignment: .leading, spacing: 5) {
            Text(label)
                .font(.system(size: 10, weight: .semibold))
                .foregroundStyle(FaderTheme.textTertiary)
            Group {
                if secure {
                    SecureField(prompt, text: text)
                } else {
                    TextField(prompt, text: text)
                        .keyboardType(keyboard)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                }
            }
            .font(.system(size: 14))
            .foregroundStyle(FaderTheme.textPrimary)
            .padding(.horizontal, 11)
            .padding(.vertical, 10)
            .background(FaderTheme.field, in: RoundedRectangle(cornerRadius: 9))
            .accessibilityLabel(label)
        }
    }

    private func connect() {
        guard !connecting else { return }
        connecting = true
        let savedPassword = password
        Task {
            let connected = await remote.connect(url: url, username: username, password: savedPassword)
            connecting = false
            if connected {
                password = ""
                app.showToast("Connected to \(remote.shareTitle).", symbol: "externaldrive.connected.to.line.below")
            }
        }
    }

    // MARK: - Browser

    private func browser(proxy: ScrollViewProxy) -> some View {
        List(selection: $selection) {
            Section {
                HStack(spacing: 10) {
                    Image(systemName: "externaldrive.connected.to.line.below")
                        .foregroundStyle(FaderTheme.accent)
                        .frame(width: 30, height: 30)
                        .background(FaderTheme.accent.opacity(0.11), in: RoundedRectangle(cornerRadius: 7))
                    VStack(alignment: .leading, spacing: 2) {
                        Text(remote.shareTitle)
                            .font(.system(size: 13, weight: .semibold))
                            .foregroundStyle(FaderTheme.textPrimary)
                        Text("WebDAV · \(remote.host) · \(remote.currentFolderName)")
                            .font(.system(size: 10))
                            .foregroundStyle(FaderTheme.textSecondary)
                            .lineLimit(1)
                    }
                    Spacer()
                    if remote.isLoading {
                        ProgressView().controlSize(.small).tint(FaderTheme.accent)
                    }
                }
                .padding(.vertical, 2)
            }

            if let error = remote.errorMessage {
                Section {
                    Label(error, systemImage: "exclamationmark.triangle.fill")
                        .font(.system(size: 11))
                        .foregroundStyle(FaderTheme.danger)
                }
            }

            if !remote.folders.isEmpty {
                Section {
                    ForEach(remote.folders) { folder in
                        Button {
                            Task { await remote.loadFolder(folder) }
                        } label: {
                            HStack(spacing: 10) {
                                Image(systemName: "folder.fill")
                                    .foregroundStyle(FaderTheme.accent)
                                Text(folder.name)
                                    .font(.system(size: 13, weight: .medium))
                                    .foregroundStyle(FaderTheme.textPrimary)
                                    .lineLimit(1)
                                Spacer()
                                Image(systemName: "chevron.right")
                                    .font(.system(size: 10, weight: .semibold))
                                    .foregroundStyle(FaderTheme.textTertiary)
                            }
                        }
                    }
                } header: {
                    Text("Folders")
                }
            }

            Section {
                if visibleTracks.isEmpty {
                    EmptyStateView(symbol: "music.note",
                                   title: remote.isLoading ? "Loading NAS…" : "No songs here",
                                   message: remote.isLoading
                                        ? "Reading the WebDAV folder."
                                        : "Choose a folder or add audio files on the NAS.")
                } else {
                    ForEach(visibleTracks) { track in
                        TrackRow(
                            track: track,
                            isCurrent: player.currentTrack?.path == track.path,
                            isPlaying: player.isPlaying,
                            isFavorite: app.isFavorite(track),
                            onPlay: {
                                Task { await remote.ensureMetadata(for: track, force: true) }
                                if let index = remote.tracks.firstIndex(where: { $0.path == track.path }) {
                                    play(track: track, index: index)
                                }
                            },
                            onAddToQueue: { app.addRemoteToQueue([track]) },
                            onAddToPlaylist: {
                                playlistTracks = [track]
                                showPlaylistPicker = true
                            },
                            onGoTo: { app.selectedTab = .playing },
                            onFavorite: {
                                app.toggleFavorite(track,
                                                   folderName: remote.currentFolderName,
                                                   folderURL: remote.currentURL?.absoluteString ?? "")
                            }
                        )
                        .tag(track.path)
                        .id(track.path)
                        .onAppear {
                            Task { await remote.ensureMetadata(for: track) }
                        }
                        .listRowBackground(FaderTheme.background)
                        .listRowInsets(EdgeInsets(top: 2, leading: 14, bottom: 2, trailing: 14))
                        .listRowSeparator(.hidden)
                    }
                }
            } header: {
                HStack {
                    Text("\(remote.tracks.count) songs · \(remote.folders.count) folders")
                        .font(.system(size: 11, weight: .semibold))
                        .foregroundStyle(FaderTheme.textTertiary)
                    Spacer()
                    Button {
                        playAll()
                    } label: {
                        Label("Play All", systemImage: "play.fill")
                            .font(.system(size: 10, weight: .semibold))
                    }
                    .disabled(remote.tracks.isEmpty)
                }
            }

            Section {
                Color.clear.frame(height: 10)
                    .listRowBackground(FaderTheme.background)
            }
        }
        .listStyle(.plain)
        .scrollContentBackground(.hidden)
        .searchable(text: $searchText, placement: .navigationBarDrawer(displayMode: .always),
                    prompt: "Search this NAS folder")
        .refreshable {
            await remote.reload()
        }
        .safeAreaInset(edge: .top, spacing: 0) {
            if editMode?.wrappedValue.isEditing == true {
                selectionBar
            }
        }
        .task(id: "\(app.focusTrackPath ?? "")|\(remote.currentURL?.absoluteString ?? "")|\(remote.tracks.count)") {
            await focusTrack(proxy)
        }
        .toolbar {
            ToolbarItem(placement: .topBarLeading) {
                Button {
                    Task { await remote.goUp() }
                } label: {
                    Label("Up", systemImage: "chevron.up")
                }
                .disabled(!remote.canGoUp)
                .accessibilityLabel("Parent folder")
            }
            ToolbarItem(placement: .topBarTrailing) {
                EditButton()
                    .font(.system(size: 12, weight: .semibold))
                    .disabled(remote.tracks.isEmpty)
            }
            ToolbarItem(placement: .topBarTrailing) {
                Menu {
                    Button { Task { await remote.reload() } } label: {
                        Label("Reload", systemImage: "arrow.clockwise")
                    }
                    if !remote.path.isEmpty {
                        Button { Task { await remote.goUp() } } label: {
                            Label("Parent Folder", systemImage: "chevron.up")
                        }
                    }
                    Divider()
                    Button(role: .destructive) {
                        remote.disconnect()
                    } label: { Label("Disconnect NAS", systemImage: "wifi.slash") }
                } label: {
                    Image(systemName: "ellipsis.circle")
                        .foregroundStyle(FaderTheme.textSecondary)
                }
                .accessibilityLabel("NAS actions")
            }
        }
    }

    private var selectionBar: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack {
                Text(selection.isEmpty ? "Select songs" : "\(selection.count) selected")
                    .font(.system(size: 13, weight: .semibold))
                    .foregroundStyle(FaderTheme.textPrimary)
                Spacer()
                Text("Add to")
                    .font(.system(size: 10, weight: .medium))
                    .foregroundStyle(FaderTheme.textTertiary)
            }
            HStack(spacing: 8) {
                selectionButton("Queue", icon: "text.badge.plus") {
                    app.addRemoteToQueue(selectedTracks)
                    selection.removeAll()
                }
                selectionButton("Favorite", icon: "heart") {
                    for track in selectedTracks where !app.isFavorite(track) {
                        app.toggleFavorite(track,
                                           folderName: remote.currentFolderName,
                                           folderURL: remote.currentURL?.absoluteString ?? "")
                    }
                    selection.removeAll()
                }
                selectionButton("Playlist", icon: "music.note.list") {
                    playlistTracks = selectedTracks
                    showPlaylistPicker = true
                }
            }
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 9)
        .background(.thinMaterial)
    }

    private func selectionButton(_ title: String, icon: String,
                                 action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Label(title, systemImage: icon)
                .font(.system(size: 11, weight: .semibold))
                .frame(maxWidth: .infinity)
                .padding(.vertical, 8)
                .background(FaderTheme.card, in: RoundedRectangle(cornerRadius: 9, style: .continuous))
        }
        .buttonStyle(.plain)
        .foregroundStyle(FaderTheme.accent)
        .disabled(selection.isEmpty)
        .accessibilityLabel(title)
    }

    private func focusTrack(_ proxy: ScrollViewProxy) async {
        guard let path = app.focusTrackPath,
              remote.tracks.contains(where: { $0.path == path }) else { return }
        try? await Task.sleep(nanoseconds: 180_000_000)
        withAnimation(.easeInOut(duration: 0.35)) {
            proxy.scrollTo(path, anchor: .center)
        }
    }

    private func play(track: Track, index: Int) {
        app.playRemoteFolder(tracks: remote.tracks, index: index,
                             name: remote.shareTitle, identifier: remote.host)
    }

    private func playAll() {
        guard !remote.tracks.isEmpty else { return }
        app.playRemoteFolder(tracks: remote.tracks, index: 0,
                             name: remote.shareTitle, identifier: remote.host)
        app.selectedTab = .playing
    }
}
