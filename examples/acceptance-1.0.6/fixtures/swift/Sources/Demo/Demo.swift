public struct Demo {
    public var names: [String] = ["Coding", "Gaming"]
    public init() {}
    public func joinedNames() -> String {
        names.joined(separator: ", ")
    }
}