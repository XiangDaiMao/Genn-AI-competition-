import Foundation
import zlib

/// The Android backup uses ordinary ZIP32 with stored or deflated files.
enum PortableZip {
    enum Failure: LocalizedError {
        case invalid, tooLarge
        var errorDescription: String? {
            self == .invalid ? "无法读取 ZIP 备份，文件可能损坏或格式不受支持。" : "朋友圈备份超过本机导入限制。"
        }
    }

    static let maximumArchive = 256 * 1024 * 1024
    private static let maximumEntry = 32 * 1024 * 1024
    private static let maximumFiles = 4096

    static func unpack(
        _ bytes: Data, include: (String) -> Bool = { $0 == "data.json" || $0 == "image_map.json" || $0.hasPrefix("images/") }
    ) throws -> [String: Data] {
        let archive = Data(bytes)
        guard archive.count <= maximumArchive else { throw Failure.tooLarge }
        guard archive.count >= 22 else { throw Failure.invalid }
        let end = stride(from: archive.count - 22, through: max(0, archive.count - 65_557), by: -1).first {
            archive.u32($0) == 0x06054b50 && $0 + 22 + Int(archive.u16($0 + 20)) == archive.count
        }
        guard let end, archive.u16(end + 4) == 0, archive.u16(end + 6) == 0 else { throw Failure.invalid }
        let count = Int(archive.u16(end + 10))
        let directorySize = Int(archive.u32(end + 12))
        let directoryStart = Int(archive.u32(end + 16))
        var position = directoryStart
        guard count <= maximumFiles, archive.u16(end + 8) == UInt16(count),
              position + directorySize == end else { throw Failure.invalid }

        var files: [String: Data] = [:]
        var decodedTotal = 0
        for _ in 0..<count {
            guard position + 46 <= end, archive.u32(position) == 0x02014b50 else { throw Failure.invalid }
            let flags = archive.u16(position + 8)
            let method = archive.u16(position + 10)
            let expectedCRC = archive.u32(position + 16)
            let compressed = Int(archive.u32(position + 20))
            let uncompressed = Int(archive.u32(position + 24))
            let nameSize = Int(archive.u16(position + 28))
            let extraSize = Int(archive.u16(position + 30))
            let commentSize = Int(archive.u16(position + 32))
            let local = Int(archive.u32(position + 42))
            let nameStart = position + 46
            let next = nameStart + nameSize + extraSize + commentSize
            guard flags & 1 == 0, next <= end,
                  let name = String(data: archive[nameStart..<(nameStart + nameSize)], encoding: .utf8),
                  local + 30 <= directoryStart, archive.u32(local) == 0x04034b50 else { throw Failure.invalid }
            position = next
            guard !name.hasSuffix("/"), include(name) else { continue }
            guard files[name] == nil else { throw Failure.invalid }
            let start = local + 30 + Int(archive.u16(local + 26)) + Int(archive.u16(local + 28))
            guard start + compressed <= directoryStart else { throw Failure.invalid }
            decodedTotal += uncompressed
            guard uncompressed <= maximumEntry, decodedTotal <= maximumArchive else { throw Failure.tooLarge }
            let payload = Data(archive[start..<(start + compressed)])
            let data: Data
            switch method {
            case 0:
                guard compressed == uncompressed else { throw Failure.invalid }
                data = payload
            case 8:
                data = try inflateRaw(payload, size: uncompressed)
            default:
                throw Failure.invalid
            }
            guard checksum(data) == expectedCRC else { throw Failure.invalid }
            files[name] = data
        }
        guard position == end else { throw Failure.invalid }
        return files
    }

    static func pack(_ files: [String: Data]) throws -> Data {
        guard files.count <= maximumFiles else { throw Failure.tooLarge }
        var archive = Data()
        var directory = Data()
        for (name, payload) in files.sorted(by: { $0.key < $1.key }) {
            let path = Data(name.utf8)
            guard path.count <= Int(UInt16.max), payload.count <= maximumEntry,
                  archive.count + directory.count + path.count * 2 + payload.count + 98 <= maximumArchive else {
                throw Failure.tooLarge
            }
            let offset = UInt32(archive.count)
            let bytes = UInt32(payload.count)
            let crc = checksum(payload)
            let nameSize = UInt16(path.count)
            archive.add(UInt32(0x04034b50))
            archive.add(UInt16(20)); archive.add(UInt16(0x0800)); archive.add(UInt16(0))
            archive.add(UInt16(0)); archive.add(UInt16(33))
            archive.add(crc); archive.add(bytes); archive.add(bytes)
            archive.add(nameSize); archive.add(UInt16(0))
            archive.append(path); archive.append(payload)

            directory.add(UInt32(0x02014b50))
            directory.add(UInt16(20)); directory.add(UInt16(20)); directory.add(UInt16(0x0800))
            directory.add(UInt16(0)); directory.add(UInt16(0)); directory.add(UInt16(33))
            directory.add(crc); directory.add(bytes); directory.add(bytes)
            directory.add(nameSize); directory.add(UInt16(0)); directory.add(UInt16(0))
            directory.add(UInt16(0)); directory.add(UInt16(0)); directory.add(UInt32(0)); directory.add(offset)
            directory.append(path)
        }
        let offset = UInt32(archive.count)
        archive.append(directory)
        archive.add(UInt32(0x06054b50))
        archive.add(UInt16(0)); archive.add(UInt16(0))
        archive.add(UInt16(files.count)); archive.add(UInt16(files.count))
        archive.add(UInt32(directory.count)); archive.add(offset); archive.add(UInt16(0))
        return archive
    }

    private static func checksum(_ bytes: Data) -> UInt32 {
        bytes.withUnsafeBytes {
            UInt32(crc32(0, $0.bindMemory(to: Bytef.self).baseAddress, uInt($0.count)))
        }
    }

    private static func inflateRaw(_ data: Data, size: Int) throws -> Data {
        var stream = z_stream()
        guard inflateInit2_(&stream, -MAX_WBITS, ZLIB_VERSION, Int32(MemoryLayout<z_stream>.size)) == Z_OK else {
            throw Failure.invalid
        }
        defer { inflateEnd(&stream) }
        var result = Data(count: max(1, size))
        let status = data.withUnsafeBytes { input in
            result.withUnsafeMutableBytes { output in
                stream.next_in = UnsafeMutablePointer(mutating: input.bindMemory(to: Bytef.self).baseAddress)
                stream.avail_in = uInt(input.count)
                stream.next_out = output.bindMemory(to: Bytef.self).baseAddress
                stream.avail_out = uInt(output.count)
                return inflate(&stream, Z_FINISH)
            }
        }
        guard status == Z_STREAM_END, stream.total_out == size, stream.total_in == data.count else {
            throw Failure.invalid
        }
        return size == 0 ? Data() : result
    }
}

private extension Data {
    func u16(_ offset: Int) -> UInt16 { UInt16(self[offset]) | UInt16(self[offset + 1]) << 8 }
    func u32(_ offset: Int) -> UInt32 { UInt32(u16(offset)) | UInt32(u16(offset + 2)) << 16 }

    mutating func add<T: FixedWidthInteger>(_ value: T) {
        Swift.withUnsafeBytes(of: value.littleEndian) { append(contentsOf: $0) }
    }
}
