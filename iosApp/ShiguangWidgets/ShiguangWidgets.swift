import AppIntents
import Foundation
import SwiftUI
import WidgetKit

@main
struct ShiguangWidgetBundle: WidgetBundle {
    var body: some Widget {
        ScheduleWidget(layout: .next)
        ScheduleWidget(layout: .compact)
        ScheduleWidget(layout: .today)
        ScheduleWidget(layout: .doubleDays)
        ScheduleWidget(layout: .vertical)
        TodayTodoWidget()
    }
}

private enum AgendaWidgetStorage {
    static let kind = "TodayTodoWidget"

    static var defaults: UserDefaults? {
        guard let group = Bundle.main.object(forInfoDictionaryKey: "ScheduleAppGroup") as? String,
              FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: group) != nil else { return nil }
        return UserDefaults(suiteName: group)
    }

    static func payload() -> AgendaWidgetPayload? {
        guard let group = Bundle.main.object(forInfoDictionaryKey: "ScheduleAppGroup") as? String,
              let directory = FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: group),
              let data = try? Data(contentsOf: directory.appendingPathComponent("todo-widget.json"))
        else { return nil }
        return try? AgendaWidgetPayload.decode(data)
    }

    static func hiddenTokens(at date: Date) -> Set<String> {
        guard let defaults else { return [] }
        return AgendaWidgetHiddenCompletions.tokens(in: defaults, now: date)
    }
}

@available(iOS 17.0, *)
struct HideCompletedAgendaWidgetItemIntent: AppIntent {
    static var title: LocalizedStringResource = "从小组件隐藏已完成待办"
    static var isDiscoverable: Bool = false

    @Parameter(title: "完成记录")
    var completionToken: String

    init() {}

    init(completionToken: String) {
        self.completionToken = completionToken
    }

    @MainActor
    func perform() async throws -> some IntentResult {
        guard let defaults = AgendaWidgetStorage.defaults,
              AgendaWidgetStorage.payload()?.items.contains(where: { $0.completionToken == completionToken }) == true else {
            return .result()
        }
        AgendaWidgetHiddenCompletions.hide(completionToken, in: defaults, now: Date())
        WidgetCenter.shared.reloadTimelines(ofKind: AgendaWidgetStorage.kind)
        return .result()
    }
}

private struct TodoEntry: TimelineEntry {
    let date: Date
    let sections: [AgendaWidgetSection]
}

private struct TodoProvider: TimelineProvider {
    func placeholder(in context: Context) -> TodoEntry {
        let now = Date()
        let calendar = WidgetDate.calendar()
        let samples: [(String, Int, String?, String?)] = [
            ("交报销材料", -1, nil, nil),
            ("整理课程笔记", 0, nil, nil),
            ("英语笔试", 11, "09:00", "11:20"),
        ]
        let items = samples.enumerated().compactMap { index, sample -> AgendaWidgetItem? in
            let (title, offset, start, end) = sample
            guard let day = calendar.date(byAdding: .day, value: offset, to: now) else { return nil }
            let key = WidgetDate.dayKey(day, calendar: calendar)
            return AgendaWidgetItem(id: Int64(index), title: title, dueDate: key, endDate: key,
                                    startTime: start, endTime: end, completed: false, completedAt: nil)
        }
        return TodoEntry(date: now, sections: AgendaWidgetSection.make(
            items: items, at: now, calendar: calendar, showOverdue: true
        ))
    }

    func getSnapshot(in context: Context, completion: @escaping (TodoEntry) -> Void) {
        let now = Date()
        completion(context.isPreview ? placeholder(in: context) : entry(
            for: now, payload: AgendaWidgetStorage.payload(), calendar: WidgetDate.calendar(),
            hiddenTokens: AgendaWidgetStorage.hiddenTokens(at: now)
        ))
    }

    func getTimeline(in context: Context, completion: @escaping (Timeline<TodoEntry>) -> Void) {
        let calendar = WidgetDate.calendar()
        let now = Date()
        let payload = AgendaWidgetStorage.payload()
        let hiddenTokens = AgendaWidgetStorage.hiddenTokens(at: now)
        let items = (payload?.items ?? []).filter { item in
            item.completionToken.map { !hiddenTokens.contains($0) } ?? true
        }
        let dates = AgendaWidgetSection.timelineDates(after: now, items: items, calendar: calendar)
        let entries = dates.map { entry(for: $0, payload: payload, calendar: calendar, hiddenTokens: hiddenTokens) }
        let refresh = payload == nil ? now.addingTimeInterval(15 * 60) : (dates.last ?? now)
        completion(Timeline(entries: entries, policy: .after(refresh)))
    }

    private func entry(for date: Date, payload: AgendaWidgetPayload?, calendar: Calendar,
                       hiddenTokens: Set<String>) -> TodoEntry {
        guard let todo = payload else { return TodoEntry(date: date, sections: []) }
        return TodoEntry(date: date, sections: AgendaWidgetSection.make(items: todo.items, at: date,
                         calendar: calendar, showOverdue: todo.showOverdue, overdueLimit: todo.overdueLimit,
                         hiddenCompletionTokens: hiddenTokens))
    }
}

private struct TodayTodoWidget: Widget {
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: AgendaWidgetStorage.kind, provider: TodoProvider()) { entry in
            TodoWidgetView(entry: entry).environment(\.locale, WidgetLanguage.locale)
        }
        .configurationDisplayName("今天")
        .description("在主屏幕查看今天、即将到期和已逾期的待办。")
        .supportedFamilies([.systemSmall, .systemMedium, .systemLarge])
        .contentMarginsDisabled()
    }
}

private struct TodoWidgetView: View {
    @Environment(\.widgetFamily) private var family
    @Environment(\.colorScheme) private var colorScheme
    let entry: TodoEntry

    private var large: Bool { family == .systemLarge }
    private var headerHeight: CGFloat { large ? 40 : 36 }
    private var headerGap: CGFloat { large ? 7 : 2 }
    private var sectionTitleHeight: CGFloat { large ? 20 : 17 }
    private let hideTouchTarget: CGFloat = 44

    private func height(for item: AgendaWidgetItem) -> CGFloat {
        CGFloat(item.rowHeight(large: large, compact: family == .systemSmall))
    }

    var body: some View {
        let destination = URL(string: "chickenday://agenda")
        let background = colorScheme == .dark ? Color(red: 0.10, green: 0.10, blue: 0.12) : Color.white
        if #available(iOSApplicationExtension 17.0, *) {
            layout.containerBackground(for: .widget) { background }.widgetURL(destination)
        } else {
            layout.background(background).widgetURL(
                family == .systemSmall ? URL(string: "chickenday://agenda?action=add") : destination
            )
        }
    }

    private var layout: some View {
        GeometryReader { geometry in
            let sections = visibleSections(height: geometry.size.height - headerHeight - headerGap)
            VStack(alignment: .leading, spacing: 0) {
                header
                if sections.isEmpty {
                    Text("暂无待办事项")
                        .font(.system(size: 14))
                        .foregroundStyle(WidgetColors.todoSecondary)
                        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
                } else {
                    VStack(alignment: .leading, spacing: 0) {
                        ForEach(sections.indices, id: \.self) { index in
                            let section = sections[index]
                            if index > 0 {
                                let pink = section.section.isOverdue || sections[index - 1].section.isOverdue
                                divider(overdue: pink)
                                    .padding(.bottom, 2)
                            }
                            sectionHeader(section.section)
                            ForEach(section.rows) { item in
                                if item.id != section.rows.first?.id {
                                    divider(overdue: false).padding(.leading, 26)
                                }
                                todoRow(item, compact: section.compactID == item.id)
                            }
                        }
                    }
                    .padding(.top, headerGap)
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        }
        .padding(.horizontal, large ? 18 : 16)
        .padding(.vertical, large ? 14 : 10)
    }

    private var header: some View {
        HStack(spacing: 0) {
            Text("待办事项")
                .font(.system(size: large ? 22 : 19, weight: .bold))
                .minimumScaleFactor(0.75)
                .foregroundStyle(Color.primary)
                .lineLimit(1)
            Spacer(minLength: 0)
            if family != .systemSmall {
                WidgetCloudSyncControl(family: family)
            } else if #available(iOSApplicationExtension 17.0, *) {
                WidgetCloudSyncControl(family: family, smallLink: true)
            }
            Link(destination: URL(string: "chickenday://agenda?action=add")!) {
                Image(systemName: "plus")
                    .font(.system(size: large ? 19 : 17, weight: .medium))
                    .foregroundStyle(WidgetColors.todoAccent)
                    .frame(width: family == .systemSmall ? 26 : headerHeight, height: headerHeight)
            }
            .accessibilityLabel("添加新待办事项")
        }
        .frame(height: headerHeight)
    }

    private func sectionHeader(_ section: AgendaWidgetSection) -> some View {
        HStack(spacing: 4) {
            Text(section.title)
                .font(.system(size: large && section.isOverdue ? 16 : (large ? 14 : 12), weight: .medium))
                .foregroundStyle(section.isOverdue ? WidgetColors.todoOverdue : WidgetColors.todoSecondary)
            Spacer(minLength: 0)
            Text("共 \(section.totalCount) 项")
                .font(.system(size: large ? 14 : 12))
                .foregroundStyle(WidgetColors.todoSecondary)
        }
        .lineLimit(1)
        .frame(height: sectionTitleHeight)
    }

    private func todoRow(_ item: AgendaWidgetItem, compact: Bool) -> some View {
        let rowHeight = compact ? CGFloat(44) : height(for: item)
        return HStack(spacing: 0) {
            if #available(iOS 17.0, *) {
                Button(intent: AgendaWidgetCompletionIntent(todoID: item.id, completed: !item.completed,
                                                             completionToken: item.completionToken ?? "")) {
                    completionIcon(item)
                        .frame(width: large ? 40 : 32, height: rowHeight)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel(item.completed ? "撤销完成" : "完成待办")
            }
            todoDetailLink(item, compact: compact, rowHeight: rowHeight)
            if #available(iOS 17.0, *), let token = item.completionToken {
                Button(intent: HideCompletedAgendaWidgetItemIntent(completionToken: token)) {
                    Image(systemName: "trash")
                        .font(.system(size: large ? 17 : 15))
                        .foregroundStyle(WidgetColors.todoSecondary)
                        .frame(width: hideTouchTarget, height: hideTouchTarget)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel("从小组件隐藏已完成待办")
            }
        }
        .frame(height: rowHeight)
    }

    private func completionIcon(_ item: AgendaWidgetItem) -> some View {
        Image(systemName: item.completed ? "checkmark.circle.fill" : "circle")
            .font(.system(size: large ? 22 : 19))
            .foregroundStyle(item.completed ? WidgetColors.todoAccent : WidgetColors.todoCheckbox)
    }

    private func todoDetailLink(_ item: AgendaWidgetItem, compact: Bool, rowHeight: CGFloat) -> some View {
        Link(destination: URL(string: "chickenday://agenda?todo=\(item.id)")!) {
            HStack(spacing: large ? 10 : 8) {
                VStack(alignment: .leading, spacing: 1) {
                    Text(item.title)
                        .font(.system(size: large ? 16 : 14))
                        .lineLimit(2)
                        .foregroundStyle(item.completed ? WidgetColors.todoSecondary : Color.primary)
                        .strikethrough(item.completed)
                    if !compact, family == .systemSmall, let location = item.location, !location.isEmpty {
                        metadataLine(icon: "location", text: location)
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                if !compact && family != .systemSmall {
                    metadata(item)
                }
            }
            .frame(height: rowHeight)
            .contentShape(Rectangle())
        }
    }

    private func metadata(_ item: AgendaWidgetItem) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            if item.dueDate != item.endDate,
               let first = WidgetDate.shortMonthDay(item.dueDate),
               let last = WidgetDate.shortMonthDay(item.endDate) {
                metadataLine(icon: "calendar", text: "\(first) - \(last)")
            }
            if let start = item.startTime {
                let time = item.endTime.map { "\(start.prefix(5)) - \($0.prefix(5))" } ?? String(start.prefix(5))
                metadataLine(icon: "clock", text: time)
            }
            if let location = item.location, !location.isEmpty {
                metadataLine(icon: "location", text: location)
            }
        }
        .frame(width: large ? 130 : 106, alignment: .leading)
    }

    private func metadataLine(icon: String, text: String) -> some View {
        HStack(spacing: 4) {
            Image(systemName: icon)
                .font(.system(size: large ? 12 : 10))
            Text(text)
                .font(.system(size: large ? 13 : 11))
                .lineLimit(1)
        }
        .foregroundStyle(WidgetColors.todoSecondary)
    }

    private func divider(overdue: Bool) -> some View {
        Rectangle()
            .fill(overdue ? WidgetColors.todoOverdueDivider : WidgetColors.todoDivider)
            .frame(height: overdue ? 2 : 1)
    }

    private struct VisibleSection {
        let section: AgendaWidgetSection
        let rows: [AgendaWidgetItem]
        let compactID: Int64?
    }

    private func visibleSections(height: CGFloat) -> [VisibleSection] {
        var remaining = height
        var visible: [VisibleSection] = []
        for section in entry.sections {
            let spacing: CGFloat = visible.last.map { $0.section.isOverdue || section.isOverdue ? 4 : 3 } ?? 0
            let available = remaining - sectionTitleHeight - spacing
            var rows: [AgendaWidgetItem] = []
            var used: CGFloat = 0
            var compactID: Int64?
            for item in section.items {
                let cost = self.height(for: item) + (rows.isEmpty ? 0 : 1)
                guard used + cost <= available else {
                    if available - used >= (rows.isEmpty ? 44 : 45) {
                        rows.append(item)
                        compactID = item.id
                        used = available
                    }
                    break
                }
                rows.append(item)
                used += cost
            }
            guard !rows.isEmpty else { break }
            visible.append(VisibleSection(section: section, rows: rows, compactID: compactID))
            remaining = available - used
            if rows.count < section.items.count { break }
        }
        return visible
    }
}

struct ScheduleEntry: TimelineEntry {
    let date: Date
    let calendar: Calendar
    let snapshot: ScheduleSnapshot?

    var today: ScheduleDay { snapshot?.day(at: date, calendar: calendar) ?? .unconfigured }

    var tomorrowDate: Date {
        let midnight = calendar.startOfDay(for: date)
        return calendar.date(byAdding: .day, value: 1, to: midnight) ?? midnight
    }

    var tomorrow: ScheduleDay { snapshot?.day(at: tomorrowDate, calendar: calendar) ?? .unconfigured }
}

struct ScheduleProvider: TimelineProvider {
    func placeholder(in context: Context) -> ScheduleEntry {
        let now = Date()
        let calendar = WidgetDate.calendar()
        return ScheduleEntry(date: now, calendar: calendar, snapshot: preview(on: now, calendar: calendar))
    }

    func getSnapshot(in context: Context, completion: @escaping (ScheduleEntry) -> Void) {
        let now = Date()
        let calendar = WidgetDate.calendar()
        let snapshot = loadSnapshot() ?? (context.isPreview ? preview(on: now, calendar: calendar) : nil)
        completion(ScheduleEntry(date: now, calendar: calendar, snapshot: snapshot))
    }

    func getTimeline(in context: Context, completion: @escaping (Timeline<ScheduleEntry>) -> Void) {
        let now = Date()
        let calendar = WidgetDate.calendar()
        let snapshot = loadSnapshot()
        let dates = snapshot?.timelineDates(after: now, calendar: calendar) ?? [now]
        let entries = dates.map { ScheduleEntry(date: $0, calendar: calendar, snapshot: snapshot) }
        let retry = now.addingTimeInterval(60 * 60)
        let nextDay = calendar.date(byAdding: .day, value: 1, to: calendar.startOfDay(for: now))
        let nextRefresh = snapshot == nil ? retry : (nextDay ?? retry).addingTimeInterval(15 * 60)
        completion(Timeline(entries: entries, policy: .after(nextRefresh)))
    }

    private func loadSnapshot() -> ScheduleSnapshot? {
        guard let appGroup = Bundle.main.object(forInfoDictionaryKey: "ScheduleAppGroup") as? String,
              !appGroup.isEmpty,
              let container = FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: appGroup)
        else { return nil }

        return try? ScheduleSnapshot.load(from: container.appendingPathComponent(ScheduleSnapshot.filename))
    }

    private func preview(on now: Date, calendar: Calendar) -> ScheduleSnapshot {
        let today = WidgetDate.dayKey(now, calendar: calendar)
        let tomorrow = calendar.date(byAdding: .day, value: 1, to: now) ?? now
        let tomorrowKey = WidgetDate.dayKey(tomorrow, calendar: calendar)
        let start = calendar.date(byAdding: .day, value: -14, to: now) ?? now
        let math = CourseSnapshot(
            id: "preview-math", name: "高等数学（上）", formattedName: "高等数学(上)", widgetShortName: "高数",
            teacher: "张老师", position: "教学楼 A203", startTime: "00:00", endTime: "23:59",
            isSkipped: false, date: today, colorIndex: 0
        )
        let networks = CourseSnapshot(
            id: "preview-networks", name: "计算机网络", formattedName: nil, widgetShortName: nil,
            teacher: "李老师", position: "实验楼 402", startTime: "10:20", endTime: "11:55",
            isSkipped: false, date: tomorrowKey, colorIndex: 1
        )
        return ScheduleSnapshot(
            semesterStartDate: WidgetDate.dayKey(start, calendar: calendar),
            semesterTotalWeeks: 20,
            firstDayOfWeek: 1,
            dataThroughDate: tomorrowKey,
            courses: [math, networks],
            colors: [
                CourseColorSnapshot(lightArgb: "FFFF9B62", darkArgb: "FFD78043"),
                CourseColorSnapshot(lightArgb: "FF5DB1E5", darkArgb: "FF559CCC")
            ]
        )
    }
}

enum WidgetLayout: String {
    case next = "NextCourseWidget"
    case compact = "CompactCoursesWidget"
    case today = "TodayCoursesWidget"
    case doubleDays = "TwoDayWidget"
    case vertical = "CourseListWidget"

    var title: LocalizedStringKey {
        switch self {
        case .next: "下一节课"
        case .compact: "紧凑课表"
        case .today: "今日课程"
        case .doubleDays: "近日课程"
        case .vertical: "课程列表"
        }
    }

    var description: LocalizedStringKey {
        switch self {
        case .next: "查看当前或下一节课的时间、地点和教师。"
        case .compact: "查看今天剩余课程，结束后预览明天的安排。"
        case .today: "查看今天的完整课程名称和上课信息。"
        case .doubleDays: "并排查看今天和明天的课程。"
        case .vertical: "按时间顺序查看课程和上课信息。"
        }
    }

    var families: [WidgetFamily] {
        switch self {
        case .next, .compact: [.systemSmall]
        case .today, .doubleDays, .vertical: [.systemMedium, .systemLarge]
        }
    }
}

private struct ScheduleWidget: Widget {
    let layout: WidgetLayout

    init() { self.init(layout: .today) }

    init(layout: WidgetLayout) { self.layout = layout }

    var body: some WidgetConfiguration {
        StaticConfiguration(kind: layout.rawValue, provider: ScheduleProvider()) { entry in
            ScheduleWidgetView(entry: entry, layout: layout).environment(\.locale, WidgetLanguage.locale)
        }
        .configurationDisplayName(Text(layout.title))
        .description(Text(layout.description))
        .supportedFamilies(layout.families)
        .contentMarginsDisabled()
    }
}
