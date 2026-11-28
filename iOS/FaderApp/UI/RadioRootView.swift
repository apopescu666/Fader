import SwiftUI
import FaderCore

struct RadioRootView: View {
    @EnvironmentObject private var app: AppState

    var body: some View {
        NavigationStack(path: $app.radioPath) {
            RadioHomeView()
                .navigationDestination(for: RadioRoute.self) { route in
                    switch route {
                    case .facets(let kind):
                        RadioFacetsView(kind: kind)
                    case .list(let spec):
                        RadioListView(spec: spec)
                    case .station(let station):
                        RadioStationView(station: station)
                    }
                }
        }
    }
}

struct RadioHomeView: View {
    @EnvironmentObject private var app: AppState
    @EnvironmentObject private var radio: RadioController
    @State private var searchText = ""
    @State private var showEditor = false

    var body: some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 18) {
                HStack(spacing: 12) {
                    ZStack {
                        RoundedRectangle(cornerRadius: 13, style: .continuous)
                            .fill(FaderTheme.accentGradient)
                        Image(systemName: "dot.radiowaves.left.and.right")
                            .font(.system(size: 21, weight: .semibold))
                            .foregroundStyle(.white)
                    }
                    .frame(width: 42, height: 42)
                    VStack(alignment: .leading, spacing: 2) {
                        Text("Radio")
                            .font(.system(size: 28, weight: .bold, design: .rounded))
                            .foregroundStyle(FaderTheme.textPrimary)
                        Text("\(radio.favoritesCount) favorites · \(radio.recentCount) recent · \(radio.customCount) custom")
                            .font(.system(size: 12))
                            .foregroundStyle(FaderTheme.textSecondary)
                    }
                    Spacer()
                }
                .padding(.top, 4)

                searchField

                if let station = radio.station, radio.isActive || radio.state == .paused {
                    nowPlayingCard(station)
                }

                FaderSectionHeader(title: "Your Radio")
                FaderCard {
                    NavigationLink(value: RadioRoute.list(.favorites)) {
                        RadioHomeRow(icon: "heart.fill", tint: FaderTheme.danger,
                                     title: "Favorites", subtitle: "\(radio.favoritesCount) stations")
                    }
                    .buttonStyle(.plain)
                    FaderDivider()
                    NavigationLink(value: RadioRoute.list(.recent)) {
                        RadioHomeRow(icon: "clock.arrow.circlepath", tint: FaderTheme.accentDeep,
                                     title: "Recently Played", subtitle: "\(radio.recentCount) stations")
                    }
                    .buttonStyle(.plain)
                    FaderDivider()
                    NavigationLink(value: RadioRoute.list(.custom)) {
                        RadioHomeRow(icon: "plus.rectangle.on.rectangle", tint: FaderTheme.gold,
                                     title: "My Stations", subtitle: "\(radio.customCount) custom stations")
                    }
                    .buttonStyle(.plain)
                }

                FaderSectionHeader(title: "Discover")
                NavigationLink(value: RadioRoute.list(.popular)) {
                    PopularRadioCard()
                }
                .buttonStyle(.plain)

                HStack(spacing: 12) {
                    NavigationLink(value: RadioRoute.facets(.countries)) {
                        DiscoveryCard(icon: "globe.europe.africa.fill",
                                      title: "Countries",
                                      subtitle: "Browse by country",
                                      tint: FaderTheme.accent)
                    }
                    .buttonStyle(.plain)
                    NavigationLink(value: RadioRoute.facets(.genres)) {
                        DiscoveryCard(icon: "guitars.fill",
                                      title: "Genres",
                                      subtitle: "Jazz, pop, news…",
                                      tint: FaderTheme.accentDeep)
                    }
                    .buttonStyle(.plain)
                }

                FaderCard {
                    Button {
                        showEditor = true
                    } label: {
                        HStack(spacing: 10) {
                            Image(systemName: "plus.circle.fill")
                                .font(.system(size: 18))
                                .foregroundStyle(FaderTheme.accent)
                            VStack(alignment: .leading, spacing: 2) {
                                Text("Add Station")
                                    .font(.system(size: 13, weight: .semibold))
                                    .foregroundStyle(FaderTheme.textPrimary)
                                Text("Paste an HTTPS stream URL")
                                    .font(.system(size: 10))
                                    .foregroundStyle(FaderTheme.textTertiary)
                            }
                            Spacer()
                            Image(systemName: "chevron.right")
                                .font(.system(size: 11, weight: .semibold))
                                .foregroundStyle(FaderTheme.textTertiary)
                        }
                        .padding(14)
                    }
                    .buttonStyle(.plain)
                }

                Text("Radio Browser directory · HTTPS streams only")
                    .font(.system(size: 9))
                    .foregroundStyle(FaderTheme.textTertiary)
                    .frame(maxWidth: .infinity)
                    .padding(.bottom, 96)
            }
            .padding(.horizontal, 16)
        }
        .background(FaderTheme.background.ignoresSafeArea())
        .navigationBarTitleDisplayMode(.inline)
        .sheet(isPresented: $showEditor) {
            StationEditorView()
        }
    }

    private var searchField: some View {
        HStack(spacing: 8) {
            Image(systemName: "magnifyingglass")
                .foregroundStyle(FaderTheme.textTertiary)
            TextField("Search all radio stations", text: $searchText)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .submitLabel(.search)
                .onSubmit {
                    let text = searchText.trimmingCharacters(in: .whitespaces)
                    guard text.count >= 2 else { return }
                    app.radioPath.append(.list(.search(text)))
                }
            if !searchText.isEmpty {
                Button {
                    searchText = ""
                } label: {
                    Image(systemName: "xmark.circle.fill")
                        .foregroundStyle(FaderTheme.textTertiary)
                }
                .buttonStyle(.plain)
            }
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 10)
        .background(FaderTheme.card, in: RoundedRectangle(cornerRadius: 11, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 11, style: .continuous)
                .strokeBorder(FaderTheme.separator.opacity(0.6), lineWidth: 0.5)
        )
    }

    private func nowPlayingCard(_ station: RadioStation) -> some View {
        HStack(spacing: 11) {
            Button {
                app.radioPath.append(.station(station))
            } label: {
                HStack(spacing: 11) {
                    RadioLogoView(station: station, size: 46)
                    VStack(alignment: .leading, spacing: 3) {
                        HStack(spacing: 6) {
                            Text(station.name)
                                .font(.system(size: 14, weight: .semibold))
                                .foregroundStyle(FaderTheme.textPrimary)
                                .lineLimit(1)
                            LiveBadge(playing: radio.state == .playing)
                        }
                        Text(radio.trackTitle ?? station.subtitle)
                            .font(.system(size: 11))
                            .foregroundStyle(FaderTheme.textSecondary)
                            .lineLimit(1)
                    }
                    Spacer(minLength: 4)
                }
            }
            .buttonStyle(.plain)
            Button {
                Haptic.tap()
                radio.togglePlayPause()
            } label: {
                Image(systemName: radio.state == .playing ? "pause.fill" : "play.fill")
                    .font(.system(size: 16, weight: .semibold))
                    .foregroundStyle(.white)
                    .frame(width: 38, height: 38)
                    .background(FaderTheme.accentGradient, in: Circle())
            }
            .buttonStyle(.plain)
        }
        .padding(12)
        .background(FaderTheme.card, in: RoundedRectangle(cornerRadius: FaderTheme.corner, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: FaderTheme.corner, style: .continuous)
                .strokeBorder(FaderTheme.accent.opacity(0.25), lineWidth: 0.8)
        )
        .shadow(color: FaderTheme.cardShadow, radius: 8, y: 2)
    }
}

struct RadioHomeRow: View {
    let icon: String
    let tint: Color
    let title: String
    let subtitle: String

    var body: some View {
        HStack(spacing: 11) {
            Image(systemName: icon)
                .font(.system(size: 14, weight: .semibold))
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
            Image(systemName: "chevron.right")
                .font(.system(size: 11, weight: .semibold))
                .foregroundStyle(FaderTheme.textTertiary)
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 11)
        .contentShape(Rectangle())
    }
}

struct PopularRadioCard: View {
    var body: some View {
        ZStack(alignment: .bottomLeading) {
            LinearGradient(colors: [FaderTheme.accent, FaderTheme.accentDeep.opacity(0.85)],
                           startPoint: .topLeading, endPoint: .bottomTrailing)
            Circle()
                .fill(.white.opacity(0.08))
                .frame(width: 140, height: 140)
                .offset(x: 230, y: -30)
            VStack(alignment: .leading, spacing: 5) {
                HStack(spacing: 6) {
                    Image(systemName: "flame.fill")
                    Text("POPULAR STATIONS")
                        .font(.system(size: 9, weight: .bold))
                        .tracking(0.8)
                }
                .foregroundStyle(.white.opacity(0.82))
                Text("What people are listening to")
                    .font(.system(size: 17, weight: .bold, design: .rounded))
                    .foregroundStyle(.white)
                    .multilineTextAlignment(.leading)
                Text("Top stations from the Radio Browser directory")
                    .font(.system(size: 11))
                    .foregroundStyle(.white.opacity(0.8))
            }
            .padding(16)
            Image(systemName: "chevron.right")
                .font(.system(size: 12, weight: .semibold))
                .foregroundStyle(.white.opacity(0.8))
                .padding(16)
                .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topTrailing)
        }
        .frame(height: 122)
        .clipShape(RoundedRectangle(cornerRadius: FaderTheme.corner, style: .continuous))
        .shadow(color: FaderTheme.accent.opacity(0.24), radius: 12, y: 5)
    }
}

struct DiscoveryCard: View {
    let icon: String
    let title: String
    let subtitle: String
    let tint: Color

    var body: some View {
        VStack(alignment: .leading, spacing: 7) {
            Image(systemName: icon)
                .font(.system(size: 18, weight: .semibold))
                .foregroundStyle(tint)
                .frame(width: 36, height: 36)
                .background(tint.opacity(0.11), in: RoundedRectangle(cornerRadius: 9))
            Text(title)
                .font(.system(size: 14, weight: .semibold))
                .foregroundStyle(FaderTheme.textPrimary)
            Text(subtitle)
                .font(.system(size: 10))
                .foregroundStyle(FaderTheme.textSecondary)
                .lineLimit(1)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(13)
        .background(FaderTheme.card, in: RoundedRectangle(cornerRadius: FaderTheme.corner, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: FaderTheme.corner, style: .continuous)
                .strokeBorder(FaderTheme.separator.opacity(0.55), lineWidth: 0.5)
        )
    }
}

struct RadioFacetsView: View {
    let kind: RadioFacetKind
    @EnvironmentObject private var radio: RadioController
    @State private var facets: [RadioFacet] = []
    @State private var searchText = ""
    @State private var isLoading = true
    @State private var error: String?

    private var filtered: [RadioFacet] {
        let q = FaderSearch.fold(searchText)
        return q.isEmpty ? facets : facets.filter { FaderSearch.fold($0.name).contains(q) }
    }

    var body: some View {
        Group {
            if isLoading {
                ProgressView("Loading \(kind == .countries ? "countries" : "genres")…")
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .tint(FaderTheme.accent)
            } else if let error, facets.isEmpty {
                EmptyStateView(symbol: "wifi.exclamationmark", title: "Directory unavailable",
                               message: error, actionTitle: "Retry") {
                    Task { await load() }
                }
                .frame(maxHeight: .infinity)
            } else {
                List {
                    Section {
                        ForEach(filtered) { facet in
                            NavigationLink(value: route(for: facet)) {
                                HStack(spacing: 10) {
                                    Text(facet.code.isEmpty ? "•" : facet.code)
                                        .font(.system(size: 10, weight: .bold))
                                        .foregroundStyle(FaderTheme.textTertiary)
                                        .frame(width: 26, alignment: .leading)
                                    Text(facet.name)
                                        .font(.system(size: 14, weight: .medium))
                                        .foregroundStyle(FaderTheme.textPrimary)
                                    Spacer()
                                    CountBadge(count: facet.count)
                                    Image(systemName: "chevron.right")
                                        .font(.system(size: 10, weight: .semibold))
                                        .foregroundStyle(FaderTheme.textTertiary)
                                }
                            }
                        }
                    } header: {
                        Text("\(filtered.count) \(kind == .countries ? "countries" : "genres")")
                            .font(.system(size: 11, weight: .semibold))
                            .foregroundStyle(FaderTheme.textTertiary)
                    }
                }
                .listStyle(.plain)
                .scrollContentBackground(.hidden)
            }
        }
        .background(FaderTheme.background.ignoresSafeArea())
        .navigationTitle(kind == .countries ? "Countries" : "Genres")
        .searchable(text: $searchText, placement: .navigationBarDrawer(displayMode: .always),
                    prompt: "Search \(kind == .countries ? "countries" : "genres")")
        .task { await load() }
    }

    private func route(for facet: RadioFacet) -> RadioRoute {
        switch kind {
        case .countries:
            return .list(.country(code: facet.code, name: facet.name, count: facet.count))
        case .genres:
            return .list(.genre(name: facet.name, count: facet.count))
        }
    }

    private func load() async {
        isLoading = true
        error = nil
        do {
            switch kind {
            case .countries:
                facets = try await radio.client.countries()
            case .genres:
                facets = try await radio.client.genres()
            }
        } catch {
            self.error = error.localizedDescription
        }
        isLoading = false
    }
}
