import Foundation

/// 书架的一个分组区块。
struct WereadShelfSection: Identifiable, Hashable {
    let id: String
    let title: String
    let books: [WereadBook]
}

/// 书架排序方式。顶部排序 tab 直接绑定它；纯数据变换，可单测。
/// 顺序 = tab 显示顺序：默认 / 更新 / 进度 / 推荐值 / 书名 / 分类。
enum WereadShelfSort: String, CaseIterable, Identifiable {
    case recent = "默认"
    case updated = "更新"
    case progress = "进度"
    case recommend = "推荐值"
    case title = "书名"
    case category = "分类"

    var id: String { rawValue }
    var label: String { rawValue }
}

/// 书架的排序与分组。
///
/// 这两段以前直接写在 `WereadShelfView` 里，是纯数据变换，跟 SwiftUI 没关系。
/// 抽出来是为了能在单元测试里跑：书架顺序错了、分组丢了，CI 直接变红，
/// 不用等装到手机上才发现。
enum WereadShelfSections {
    /// 按最近阅读倒序。`updatedAt` 全是 0 的老数据保持接口原顺序，
    /// 免得「一升级顺序全乱」。
    static func sorted(_ books: [WereadBook]) -> [WereadBook] {
        books
            .enumerated()
            .sorted { left, right in
                if left.element.updatedAt == right.element.updatedAt {
                    return left.offset < right.offset
                }
                return left.element.updatedAt > right.element.updatedAt
            }
            .map { $0.element }
    }

    /// 按指定方式排序。recent 复用 sorted（稳定、老数据不打乱）；
    /// 其余都是纯内存排序，6S 上不做任何网络/图片解码。
    static func sorted(_ books: [WereadBook], by sort: WereadShelfSort) -> [WereadBook] {
        switch sort {
        case .recent:
            return sorted(books)
        case .updated:
            // 与 recent 同源：接口只给 updatedAt 一个时间字段。
            return sorted(books)
        case .progress:
            return books.enumerated().sorted { left, right in
                if left.element.progress == right.element.progress {
                    return left.offset < right.offset
                }
                return left.element.progress > right.element.progress
            }.map { $0.element }
        case .recommend:
            // 推荐值接口不一定下发：没下发时全为 0，退化为书名序，不乱排。
            return books.sorted { left, right in
                if left.recommend == right.recommend {
                    return (left.title as NSString).localizedCompare(right.title) == .orderedAscending
                }
                return left.recommend > right.recommend
            }
        case .title:
            return books.sorted { left, right in
                (left.title as NSString).localizedCompare(right.title) == .orderedAscending
            }
        case .category:
            // 官方 category（如「文学-外国文学」），分类相同再按书名。
            return books.sorted { left, right in
                if left.category != right.category {
                    return (left.category as NSString).localizedCompare(right.category) == .orderedAscending
                }
                return (left.title as NSString).localizedCompare(right.title) == .orderedAscending
            }
        }
    }

    /// 线上书架的分组（`shelf/sync` 里的 `bookGroups`）。
    /// 一个分组都认不出来就平铺，不硬造「最近阅读 / 全部」这种假分组。
    /// sort 默认 .recent 保持旧行为（单测与进页顺序不变）。
    static func make(_ books: [WereadBook], sort: WereadShelfSort = .recent) -> [WereadShelfSection] {
        let sorted = sorted(books, by: sort)
        var order: [String] = []
        var buckets: [String: [WereadBook]] = [:]
        for book in sorted where !book.group.isEmpty {
            if buckets[book.group] == nil { order.append(book.group) }
            buckets[book.group, default: []].append(book)
        }
        var result = order.map { name in
            WereadShelfSection(id: name, title: name, books: buckets[name] ?? [])
        }
        let ungrouped = sorted.filter { $0.group.isEmpty }
        if !ungrouped.isEmpty {
            if result.isEmpty {
                result = [WereadShelfSection(id: "__all__", title: "", books: ungrouped)]
            } else {
                result.append(WereadShelfSection(id: "__ungrouped__", title: "未分组", books: ungrouped))
            }
        }
        return result
    }
}