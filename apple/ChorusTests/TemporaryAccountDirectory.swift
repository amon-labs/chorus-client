import Foundation

struct TemporaryAccountDirectory {
    let url = URL.temporaryDirectory.appending(path: UUID().uuidString, directoryHint: .isDirectory)

    func remove() {
        try? FileManager.default.removeItem(at: url)
    }
}
