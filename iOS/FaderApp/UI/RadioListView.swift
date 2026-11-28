import SwiftUI
import FaderCore

struct RadioListView: View {
    let spec: RadioSpec
    @EnvironmentObject private var app: AppState
    @EnvironmentObject private var radio: RadioController

    @State private var serverStations: [RadioStation] = []
    @State private var filterText = ""
    @State private var sort: RadioSort = .popularity
    @State private var page = 0
    @State private var canLoadMore = false
    @State private var isLoading = false
    @State private var error: String?
    @State private var didLoad = false

    private let pageSize = 50

    private var localStations: [RadioStation]? {
        switch spec {
        case .favorites: return radio.favorites
        case .recent: return radio.recent
        case .custom: return radio.custom
        default: return nil
        }
    }

    private var isLocal: Bool { localStations != nil }

    private var allStations: [RadioStation] {
        localStations ?? serverStations
    }

    private var visibleStations: [RadioStation] {
        let q = FaderSearch.fold(filterText)
        let filtered = q.isEmpty ? allStations : allStations.filter {
            FaderSearch.fold($0.name + " " + $0.subtitle + " " + $0.tags.joined(separator: " ")).contains(q)
        }
        return sort.sorted(filtered)
    }

    private var origin: RadioOrigin {
        switch spec {
        case .favorites: return .favorites
        case .recent: return .recent
        case .custom: return .custom
        case .popular: return .popular
        case .country: return .country
        case .genre: return .genre
        case .search: return .search
        }
    }

    var body: some View {
        Group {
            if (isLoading || !didLoad) && visibleStations.isEmpty {
                ProgressView("Loading stations…")
                    .tint(FaderTheme.accent)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else if let error, allStations.isEmpty {
                EmptyStateView(symbol: "wifi.exclamationmark",
                               title: "Couldn't load stations",
                               message: error,
                               actionTitle: "Retry") {
                    Task { await load(reset: true) }
                }
                .frame(maxHeight: .infinity)
            } else if visibleStations.isEmpty {
                EmptyStateView(
                    symbol: emptySymbol,
                    title: emptyTitle,
                    message: emptyMessage
                )
                .frame(maxHeight: .infinity)
            } else {
                list
            }
        }
        .background(FaderTheme.background.ignoresSafeArea())
        .navigationTitle(spec.title)
        .navigationBarTitleDisplayMode(spec.isSearch ? .inline : .large)
        .searchable(text: $filterText, placement: .navigationBarDrawer(displayMode: .always),
                    prompt: "Filter these stations")
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                Menu {
                    Button { playAll() } label: { Label("Play All", systemImage: "play.fill") }
                    Divider()
                    ForEach(RadioSort.allCases) { option in
                        Button {
                            sort = option
                            if !isLocal {
                                Task { await load(reset: true) }
                            }
                        } label: {
                            if sort == option {
                                Label(option.title, systemImage: "checkmark")
                            } else {
                                Text(option.title)
                            }
                        }
                    }
                    Divider()
                    Button { Task { await load(reset: true) } } label: {
                        Label("Refresh", systemImage: "arrow.clockwise")
                    }
                    if case .recent = spec {
                        Button(role: .destructive) {
                            radio.clearRecent()
                            app.showToast("Recently Played cleared.", symbol: "clock")
                        } label: { Label("Clear Recently Played", systemImage: "trash") }
                    }
                } label: {
                    Image(systemName: "ellipsis.circle")
                        .foregroundStyle(FaderTheme.textSecondary)
                }
                .accessibilityLabel("Station list actions")
            }
        }
        .task(id: spec) {
            guard !didLoad else { return }
            didLoad = true
            if isLocal {
                isLoading = false
            } else {
                await load(reset: true)
            }
        }
    }

    private var list: some View {
        List {
            if let error, !allStations.isEmpty {
                Section {
                    HStack(spacing: 8) {
                        Image(systemName: "exclamationmark.triangle.fill")
                            .foregroundStyle(FaderTheme.danger)
                        Text(error)
                            .font(.system(size: 11))
                            .foregroundStyle(FaderTheme.textSecondary)
                    }
                    .listRowBackground(FaderTheme.danger.opacity(0.08))
                }
            }
            Section {
                ForEach(Array(visibleStations.enumerated()), id: \.element.id) { index, station in
                    RadioRow(
                        station: station,
                        isCurrent: radio.station?.id == station.id,
                        isPlaying: radio.state == .playing,
                        isFavorite: radio.isFavorite(station),
                        onOpen: { app.radioPath.append(.station(station)) },
                        onPlay: { play(station, index: index) },
                        onFavorite: {
                            let isNowFavorite = radio.toggleFavorite(station)
                            Haptic.tap()
                            app.showToast(isNowFavorite ? "Added to Favorites." : "Removed from Favorites.",
                                          symbol: isNowFavorite ? "heart.fill" : "heart")
                        }
                    )
                    .listRowBackground(FaderTheme.background)
                    .listRowInsets(EdgeInsets(top: 2, leading: 14, bottom: 2, trailing: 14))
                    .listRowSeparator(.hidden)
                    .swipeActions(edge: .trailing, allowsFullSwipe: false) {
                        if case .recent = spec {
                            Button(role: .destructive) {
                                radio.removeRecent([station.id])
                            } label: { Label("Remove", systemImage: "trash") }
                        }
                        if case .favorites = spec {
                            Button(role: .destructive) {
                                _ = radio.toggleFavorite(station)
                            } label: { Label("Unfavorite", systemImage: "heart.slash") }
                        }
                    }
                    .onAppear {
                        if index == visibleStations.count - 1, canLoadMore, !isLoading, !isLocal {
                            Task { await load(reset: false) }
                        }
                    }
                }
            } header: {
                HStack {
                    Text("\(visibleStations.count) stations")
                        .font(.system(size: 11, weight: .semibold))
                        .foregroundStyle(FaderTheme.textTertiary)
                    Spacer()
                    if filterText.isEmpty, canLoadMore {
                        Text("More available")
                            .font(.system(size: 10))
                            .foregroundStyle(FaderTheme.textTertiary)
                    }
                }
            }
            if canLoadMore, !isLocal {
                Section {
                    if isLoading {
                        HStack {
                            Spacer()
                            ProgressView().tint(FaderTheme.accent)
                            Spacer()
                        }
                        .listRowBackground(FaderTheme.background)
                    } else {
                        Button {
                            Task { await load(reset: false) }
                        } label: {
                            Text("Load More Stations")
                                .font(.system(size: 13, weight: .semibold))
                                .foregroundStyle(FaderTheme.accent)
                                .frame(maxWidth: .infinity)
                        }
                        .listRowBackground(FaderTheme.background)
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
        .refreshable {
            if !isLocal { await load(reset: true) }
        }
    }

    private var emptySymbol: String {
        switch spec {
        case .favorites: return "heart"
        case .recent: return "clock"
        case .custom: return "plus.rectangle.on.rectangle"
        case .search: return "magnifyingglass"
        default: return "dot.radiowaves.left.and.right"
        }
    }

    private var emptyTitle: String {
        switch spec {
        case .favorites: return "No favorites yet"
        case .recent: return "Nothing played yet"
        case .custom: return "No custom stations"
        case .search: return "No stations found"
        default: return "No stations"
        }
    }

    private var emptyMessage: String {
        switch spec {
        case .favorites: return "Tap the heart on any station to keep it here."
        case .recent: return "Stations appear here after they start playing."
        case .custom: return "Add your own HTTPS stream from Radio."
        case .search: return "Try a different name, country or genre."
        default: return "The directory returned no stations."
        }
    }

    private func play(_ station: RadioStation, index: Int) {
        if radio.station?.id == station.id {
            radio.togglePlayPause()
            app.selectedTab = .radio
            return
        }
        radio.playList(visibleStations, index: index, title: spec.title, origin: origin)
        app.presentation = .radio
        app.selectedTab = .radio
    }

    private func playAll() {
        guard let first = visibleStations.first else { return }
        radio.playList(visibleStations, index: 0, title: spec.title, origin: origin)
        _ = first
        app.presentation = .radio
        app.selectedTab = .radio
    }

    private func load(reset: Bool) async {
        guard !isLocal else {
            isLoading = false
            return
        }
        if isLoading { return }
        if !reset, !canLoadMore { return }
        isLoading = true
        if reset {
            page = 0
            canLoadMore = false
            if serverStations.isEmpty { error = nil }
        }
        error = nil
        let currentPage = page
        do {
            let result: [RadioStation]
            switch spec {
            case .popular:
                result = try await radio.client.popular(limit: 60)
            case .country(let code, _, _):
                result = try await radio.client.search(RadioQuery(countryCode: code, page: currentPage,
                                                                  pageSize: pageSize, sort: sort))
            case .genre(let name, _):
                result = try await radio.client.search(RadioQuery(tag: name, page: currentPage,
                                                                  pageSize: pageSize, sort: sort))
            case .search(let text):
                result = try await radio.client.search(RadioQuery(text: text, page: currentPage,
                                                                  pageSize: pageSize, sort: sort))
            case .favorites, .recent, .custom:
                result = []
            }
            if reset {
                serverStations = result
            } else {
                var seen = Set(serverStations.map(\.id))
                serverStations.append(contentsOf: result.filter { seen.insert($0.id).inserted })
            }
            page += 1
            switch spec {
            case .popular: canLoadMore = false
            case .country, .genre, .search: canLoadMore = result.count >= pageSize && page < 20
            case .favorites, .recent, .custom: canLoadMore = false
            }
        } catch {
            if serverStations.isEmpty { self.error = error.localizedDescription }
        }
        isLoading = false
    }
}

private extension RadioSpec {
    var isSearch: Bool {
        if case .search = self { return true }
        return false
    }
}
