import Foundation

/// Small ID3v2 reader for HLS timed metadata. ICY metadata is handled natively
/// by AVPlayerItemMetadataOutput; HLS ID3 is interpreted here.
public enum ID3Parser {
    public struct Frame {
        public let id: String
        public let key: String?
        public let info: String?
        public let value: String
    }

    public static func fields(from data: Data) -> (artist: String?, title: String?, streamTitle: String?) {
        var fields: (artist: String?, title: String?, streamTitle: String?) = (nil, nil, nil)
        for frame in parse(data) {
            let key = (frame.key ?? frame.id).lowercased()
            let info = (frame.info ?? "").lowercased()
            if info.contains("streamtitle") || key.contains("streamtitle") {
                fields.streamTitle = frame.value
            } else if key == "title" || frame.id == "TIT2" {
                fields.title = frame.value
            } else if key == "artist" || frame.id == "TPE1" {
                fields.artist = frame.value
            }
        }
        return fields
    }

    public static func parse(_ data: Data) -> [Frame] {
        guard data.count >= 10 else { return [] }
        var start = data.startIndex
        if data[start] != 0x49 || data[start + 1] != 0x44 || data[start + 2] != 0x33 {
            guard let found = findHeader(data) else { return [] }
            start = found
        }
        guard data.count >= start - data.startIndex + 10 else { return [] }
        let major = data[start + 3]
        guard major == 3 || major == 4 else { return [] }
        let size = syncsafe(data, offset: start + 6)
        let end = min(data.endIndex, start + 10 + size)
        var offset = start + 10
        var frames: [Frame] = []
        while offset + 10 <= end {
            let id = String(bytes: data[offset..<offset + 4], encoding: .ascii) ?? ""
            guard id.count == 4, id.allSatisfy({ $0.isUppercase || $0.isNumber }) else { break }
            let frameSize = major == 4 ? syncsafe(data, offset: offset + 4) : Int(data[offset + 4]) << 24
                | Int(data[offset + 5]) << 16 | Int(data[offset + 6]) << 8 | Int(data[offset + 7])
            guard frameSize > 0, offset + 10 + frameSize <= end else { break }
            let body = data.subdata(in: (offset + 10)..<(offset + 10 + frameSize))
            if let frame = parseFrame(id: id, body: body) { frames.append(frame) }
            offset += 10 + frameSize
            if offset < end, data[offset] == 0 { break }
        }
        return frames
    }

    private static func parseFrame(id: String, body: Data) -> Frame? {
        guard !body.isEmpty else { return nil }
        let encoding = body[body.startIndex]
        let content = body.dropFirst()
        if id == "TIT2" || id == "TT2" {
            return Frame(id: id, key: "title", info: nil, value: decode(content, encoding: encoding))
        }
        if id == "TPE1" || id == "TP1" {
            return Frame(id: id, key: "artist", info: nil, value: decode(content, encoding: encoding))
        }
        if id == "TALB" || id == "TAL" {
            return Frame(id: id, key: "album", info: nil, value: decode(content, encoding: encoding))
        }
        if id == "TXXX" || id == "TXX" {
            let split = splitEncoded(content, encoding: encoding)
            let description = decode(split.value, encoding: encoding)
            let remaining = content.dropFirst(split.consumed)
            let value = decode(remaining, encoding: encoding)
            return Frame(id: "TXXX", key: nil, info: description, value: value.isEmpty ? description : value)
        }
        return nil
    }

    private static func decode(_ data: Data, encoding: UInt8) -> String {
        let text: String?
        switch encoding {
        case 0:
            text = String(data: data, encoding: .isoLatin1)
        case 1:
            if data.count >= 2, data[data.startIndex] == 0xFF, data[data.startIndex + 1] == 0xFE {
                text = String(data: data.dropFirst(2), encoding: .utf16LittleEndian)
            } else if data.count >= 2, data[data.startIndex] == 0xFE, data[data.startIndex + 1] == 0xFF {
                text = String(data: data.dropFirst(2), encoding: .utf16BigEndian)
            } else {
                text = String(data: data, encoding: .utf16LittleEndian)
            }
        case 2:
            text = String(data: data, encoding: .utf16BigEndian)
        default:
            text = String(data: data, encoding: .utf8)
        }
        return (text ?? "").replacingOccurrences(of: "\0", with: "")
            .trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private static func splitEncoded(_ data: Data, encoding: UInt8) -> (value: Data, consumed: Int) {
        if encoding == 1 || encoding == 2 {
            let bytes = Array(data)
            var index = 0
            while index + 1 < bytes.count {
                if bytes[index] == 0 && bytes[index + 1] == 0 {
                    return (Data(bytes[0..<index]), index + 2)
                }
                index += 2
            }
            return (data, data.count)
        }
        if let index = data.firstIndex(of: 0) {
            return (data[data.startIndex..<index], data.distance(from: data.startIndex, to: index) + 1)
        }
        return (data, data.count)
    }

    private static func syncsafe(_ data: Data, offset: Data.Index) -> Int {
        (Int(data[offset] & 0x7F) << 21) | (Int(data[offset + 1] & 0x7F) << 14)
            | (Int(data[offset + 2] & 0x7F) << 7) | Int(data[offset + 3] & 0x7F)
    }

    private static func findHeader(_ data: Data) -> Data.Index? {
        guard data.count > 3 else { return nil }
        for offset in data.startIndex..<min(data.endIndex, data.startIndex + 512) {
            if offset + 2 < data.endIndex,
               data[offset] == 0x49, data[offset + 1] == 0x44, data[offset + 2] == 0x33 {
                return offset
            }
        }
        return nil
    }
}
