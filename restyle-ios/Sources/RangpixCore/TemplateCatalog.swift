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

    public var categoryNames: [String] {
        ["All"] + categories.map(\.name)
    }

    /// Returns styles for the main Styles grid. When viewing `"All"`, interleaves trending
    /// carousel styles at random (seed-stable) positions throughout the grid after the first
    /// two non-carousel tiles so they are also discoverable while scrolling.
    public func mainScrollStyles(category: String = "All", seed: UInt64) -> [StyleTemplate] {
        if category != "All" {
            return styles.filter { template in
                let name = template.category.trimmingCharacters(in: .whitespacesAndNewlines)
                return (name.isEmpty ? "More Styles" : name) == category
            }
        }
        if trending.isEmpty { return styles }
        let trendingIds = Set(trending.map(\.id))
        var carouselInList: [StyleTemplate] = []
        var rest: [StyleTemplate] = []
        for template in styles {
            if trendingIds.contains(template.id) {
                carouselInList.append(template)
            } else {
                rest.append(template)
            }
        }
        return Self.interleaveCarousel(base: rest, carousel: carouselInList, seed: seed)
    }

    private static func interleaveCarousel(
        base: [StyleTemplate],
        carousel: [StyleTemplate],
        seed: UInt64
    ) -> [StyleTemplate] {
        if carousel.isEmpty { return base }
        var rng = SeededGenerator(seed: seed)
        let shuffled = carousel.shuffled(using: &rng)
        if base.isEmpty { return shuffled }

        let lead = min(2, base.count)
        let tailCount = base.count - lead
        var buckets = Array(repeating: [StyleTemplate](), count: tailCount + 1)

        for (idx, item) in shuffled.enumerated() {
            let segStart = (idx * (tailCount + 1)) / shuffled.count
            let segEnd = max(segStart + 1, ((idx + 1) * (tailCount + 1)) / shuffled.count)
            let upper = min(segEnd, tailCount + 1)
            let slot = Int.random(in: segStart..<upper, using: &rng)
            buckets[slot].append(item)
        }

        var result: [StyleTemplate] = []
        result.reserveCapacity(base.count + shuffled.count)
        result.append(contentsOf: base.prefix(lead))
        for i in 0...tailCount {
            result.append(contentsOf: buckets[i])
            if i < tailCount {
                result.append(base[lead + i])
            }
        }
        return result
    }

    public var minStyleCredits: Int {
        all.map(\.creditCost).filter { $0 > 0 }.min() ?? 10
    }
}

/// Deterministic SplitMix64 generator so carousel interleaving stays stable across view redraws.
private struct SeededGenerator: RandomNumberGenerator {
    private var state: UInt64

    init(seed: UInt64) {
        self.state = seed
    }

    mutating func next() -> UInt64 {
        state &+= 0x9e3779b97f4a7c15
        var z = state
        z = (z ^ (z >> 30)) &* 0xbf58476d1ce4e5b9
        z = (z ^ (z >> 27)) &* 0x94d049bb133111eb
        return z ^ (z >> 31)
    }
}
