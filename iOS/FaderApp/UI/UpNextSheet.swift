import SwiftUI
import FaderCore

struct UpNextSheet: View {
    @EnvironmentObject private var app: AppState
    @EnvironmentObject private var radio: RadioController
    @EnvironmentObject private var player: FaderPlayer
    @Environment(\.dismiss) private var dismiss

    private enum Source: String, CaseIterable, Identifiable {
        case current, favorites
        var id: String { rawValue }
        var title: String { self == .current ? "Up Next" : "Favorites" }
    }

    @State private var source: Source = .current
    @State private var filterText = ""

    private var stations: [RadioStation] {
        let base: [RadioStation]
        switch source {
        case .current: base = radio.activeList?.stations ?? []
        case .favorites: base = radio.favorites
        }
        let q = FaderSearch.fold(filterText)
        guard !q.isEmpty else { return base }
        return base.filter {
            FaderSearch.fold($0.name + " " + $0.subtitle).contains(q)
        }
    }

    var body: some View {
        NavigationStack {
            List {
                Section {
                    Picker("Source", selection: $source) {
                        ForEach(Source.allCases) { option in
                            Text(option.title).tag(option)
                        }
                    }
                    .pickerStyle(.segmented)
                    .listRowBackground(FaderTheme.background)
                }
                if stations.isEmpty {
                    EmptyStateView(symbol: "dot.radiowaves.left.and.right",
                                   title: source == .current ? "No Up Next stations" : "No favorites yet",
                                   message: source == .current
                                        ? "Start a station from a list to build Up Next."
                                        : "Tap a heart on any station to save it.")
                    .listRowBackground(FaderTheme.background)
                } else {
                    Section {
                        ForEach(Array(stations.enumerated()), id: \.element.id) { index, station in
                            RadioRow(
                                station: station,
                                isCurrent: radio.station?.id == station.id,
                                isPlaying: radio.state == .playing,
                                isFavorite: radio.isFavorite(station),
                                onOpen: {
                                    app.radioPath.append(.station(station))
                                    dismiss()
                                },
                                onPlay: {
                                    let title = source == .current ? (radio.activeList?.title ?? "Up Next") : "Favorites"
                                    let origin: RadioOrigin = source == .current ? (radio.activeList?.origin ?? .other) : .favorites
                                    radio.playList(stations, index: index, title: title, origin: origin)
                                    app.presentation = .radio
                                    app.selectedTab = .radio
                                    dismiss()
                                },
                                onFavorite: {
                                    let now = radio.toggleFavorite(station)
                                    app.showToast(now ? "Added to Favorites." : "Removed from Favorites.",
                                                  symbol: now ? "heart.fill" : "heart")
                                }
                            )
                            .listRowBackground(FaderTheme.background)
                            .listRowInsets(EdgeInsets(top: 2, leading: 14, bottom: 2, trailing: 14))
                            .listRowSeparator(.hidden)
                        }
                    }
                }
                if player.currentTrack != nil {
                    Section {
                        Button {
                            app.presentation = .music
                            app.selectedTab = .playing
                            dismiss()
                        } label: {
                            HStack(spacing: 9) {
                                Image(systemName: "music.note")
                                    .foregroundStyle(FaderTheme.accent)
                                VStack(alignment: .leading, spacing: 2) {
                                    Text("Music paused while listening")
                                        .font(.system(size: 12, weight: .semibold))
                                        .foregroundStyle(FaderTheme.textPrimary)
                                    Text(player.currentTrack?.title ?? "")
                                        .font(.system(size: 10))
                                        .foregroundStyle(FaderTheme.textSecondary)
                                        .lineLimit(1)
                                }
                                Spacer()
                            }
                        }
                        .listRowBackground(FaderTheme.background)
                    }
                }
            }
            .listStyle(.plain)
            .scrollContentBackground(.hidden)
            .background(FaderTheme.background.ignoresSafeArea())
            .navigationTitle("Up Next")
            .navigationBarTitleDisplayMode(.inline)
            .searchable(text: $filterText, placement: .navigationBarDrawer(displayMode: .always),
                        prompt: "Filter stations")
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("Done") { dismiss() }
                }
            }
            .onChange(of: source) { _, _ in Haptic.select() }
        }
        .presentationDetents([.medium, .large])
    }
}
