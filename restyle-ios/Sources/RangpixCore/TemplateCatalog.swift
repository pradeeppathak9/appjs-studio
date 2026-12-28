import Foundation

/// Groups Studio's flat template list into the same sections as Rangpix Android:
/// - `trending`: up to 5 templates tagged `"trending"` (including trending Travel items)
/// - `travelAnywhere`: hero template `travel-anywhere`
/// - `travelDestinations`: Travel category templates (excluding `travel-anywhere`)
/// - `styles` / `categories`: non-Travel templates for the main Styles tab
public struct TemplateCatalog: Sendable, Equatable {
    public let all: [StyleTemplate]

    public init(templates: [StyleTemplate]) {
        self.all = templates
    }

    public var trending: [StyleTemplate] {
        let tagged = all.filter(\.isTrending)
        if !tagged.isEmpty { return Array(tagged.prefix(5)) }
        return Array(all.prefix(1))
    }

    public var travelAnywhere: StyleTemplate? {
        all.first { $0.slug == "travel-anywhere" }
    }

    public var travelDestinations: [StyleTemplate] {
        all.filter { $0.isTravel && $0.slug != "travel-anywhere" }
    }

    public var hasTravel: Bool {
        travelAnywhere != nil || !travelDestinations.isEmpty
    }

    public var styles: [StyleTemplate] {
        all.filter { !$0.isTravel }
    }

    public struct CategorySection: Identifiable, Equatable, Sendable {
        public var id: String { name }
        public let name: String
        public let templates: [StyleTemplate]
    }

    public var categories: [CategorySection] {
        var order: [String] = []
        var grouped: [String: [StyleTemplate]] = [:]
        for t in styles {
            let name = t.category.trimmingCharacters(in: .whitespacesAndNewlines)
            let key = name.isEmpty ? "More Styles" : name
            if grouped[key] == nil { order.append(key) }
            grouped[key, default: []].append(t)
        }
        return order.map { CategorySection(name: $0, templates: grouped[$0] ?? []) }
    }

    public var minStyleCredits: Int {
        all.map(\.creditCost).filter { $0 > 0 }.min() ?? 10
    }
}
