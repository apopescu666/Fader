import Foundation
import FaderCore

enum FaderTab: String, CaseIterable, Hashable {
    case library, radio, search, playing

    var title: String {
        switch self {
        case .library: return "Library"
        case .radio: return "Radio"
        case .search: return "Search"
        case .playing: return "Playing"
        }
    }

    var symbol: String {
        switch self {
        case .library: return "square.stack"
        case .radio: return "dot.radiowaves.left.and.right"
        case .search: return "magnifyingglass"
        case .playing: return "play.circle"
        }
    }
}

enum PresentationSource: String {
    case music, radio
}

enum LibraryRoute: Hashable {
    case queue
    case folder(UUID)
    case playlist(UUID)
    case remote
    case favorites
}

enum RadioSpec: Hashable {
    case popular
    case favorites
    case recent
    case custom
    case country(code: String, name: String, count: Int)
    case genre(name: String, count: Int)
    case search(String)

    var title: String {
        switch self {
        case .popular: return "Popular Stations"
        case .favorites: return "Favorites"
        case .recent: return "Recently Played"
        case .custom: return "My Stations"
        case .country(_, let name, _): return name
        case .genre(let name, _): return name
        case .search(let text): return "Search · \(text)"
        }
    }
}

enum RadioFacetKind: Hashable {
    case countries, genres
}

enum RadioRoute: Hashable {
    case facets(RadioFacetKind)
    case list(RadioSpec)
    case station(RadioStation)
}

struct PlaylistResolution {
    var tracks: [Track]
    var missing: [String]
    var missingPaths: [String]
}

struct ToastMessage: Identifiable, Equatable {
    let id = UUID()
    let text: String
    var symbol: String = "info.circle"
}
