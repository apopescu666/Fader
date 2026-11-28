import Foundation

public enum FaderReorderEngine {
    public static func reorder(_ ids: [String], moving sourceID: String, toInsertionSlot slot: Int) -> [String]? {
        guard slot >= 0, slot <= ids.count else { return nil }
        guard Set(ids).count == ids.count, let sourceIndex = ids.firstIndex(of: sourceID) else { return nil }
        var result = ids
        result.remove(at: sourceIndex)
        let insertion = slot - (sourceIndex < slot ? 1 : 0)
        guard insertion >= 0, insertion <= result.count else { return nil }
        result.insert(sourceID, at: insertion)
        return result
    }
}
