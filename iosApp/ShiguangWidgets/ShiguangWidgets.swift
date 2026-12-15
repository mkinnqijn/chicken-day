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
    static let kind = AgendaWidgetCompletionIssue.kind

    static var defaults: UserDefaults? {
        guard let group = Bundle.main.object(forInfoDictionaryKey: "ScheduleAppGroup") as? String,
              FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: group) != nil else { return nil }
        return UserDefaults(suiteName: group)
    }

    static func payload() -> AgendaWidgetPayload? {
        guard let group = Bundle.main.object(forInfoDictionaryKey: "ScheduleAppGroup") as? String,
              let directory = FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: group)
        else { return nil }
        return AgendaWidgetPayload.read(from: directory.appendingPathComponent("todo-widget.json"))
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
    var unavailable = false
    var completionIssue: AgendaWidgetCompletionIssue? = nil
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
            hiddenTokens: AgendaWidgetStorage.hiddenTokens(at: now),
            completionIssue: AgendaWidgetCompletionIssue.load(at: now)?.issue
        ))
    }

    func getTimeline(in context: Context, completion: @escaping (Timeline<TodoEntry>) -> Void) {
        let calendar = WidgetDate.calendar()
        let now = Date()
        let issue = AgendaWidgetCompletionIssue.load(at: now)
        guard let payload = AgendaWidgetStorage.payload() else {
            var entries = [TodoEntry(date: now, sections: [], unavailable: true, completionIssue: issue?.issue)]
            if let issue { entries.append(TodoEntry(date: issue.expiresAt, sections: [], unavailable: true)) }
            completion(Timeline(entries: entries, policy: .after(now.addingTimeInterval(15 * 60))))
            return
        }
        let hiddenTokens = AgendaWidgetStorage.hiddenTokens(at: now)
        var entries = AgendaWidgetSection.timeline(
            after: now, payload: payload, calendar: calendar, hiddenCompletionTokens: hiddenTokens
        ).map { snapshot in
            let currentIssue = issue.flatMap { snapshot.date < $0.expiresAt ? $0.issue : nil }
            return TodoEntry(date: snapshot.date, sections: snapshot.sections, completionIssue: currentIssue)
        }
        let refresh = entries.last?.date ?? now.addingTimeInterval(15 * 60)
        if let issue, issue.expiresAt < refresh, !entries.contains(where: { $0.date == issue.expiresAt }) {
            entries.append(entry(for: issue.expiresAt, payload: payload, calendar: calendar, hiddenTokens: hiddenTokens))
            entries.sort { $0.date < $1.date }
        }
        completion(Timeline(entries: entries, policy: .after(refresh)))
    }

    private func entry(for date: Date, payload: AgendaWidgetPayload?, calendar: Calendar,
                       hiddenTokens: Set<String>, completionIssue: AgendaWidgetCompletionIssue? = nil) -> TodoEntry {
        guard let todo = payload else {
            return TodoEntry(date: date, sections: [], unavailable: true, completionIssue: completionIssue)
        }
        return TodoEntry(date: date, sections: AgendaWidgetSection.make(items: todo.items, at: date,
                         calendar: calendar, showOverdue: todo.showOverdue, overdueLimit: todo.overdueLimit,
                         hiddenCompletionTokens: hiddenTokens), completionIssue: completionIssue)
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

@available(iOS 17.0, *)
private struct AgendaCompletionStyle: ToggleStyle {
    let large: Bool
    let width: CGFloat
    let height: CGFloat

    func makeBody(configuration: Configuration) -> some View {
        Button {
            configuration.isOn.toggle()
        } label: {
            Image(systemName: configuration.isOn ? "checkmark.circle.fill" : "circle")
                .font(.system(size: large ? 22 : 19))
                .foregroundStyle(configuration.isOn ? WidgetColors.todoAccent : WidgetColors.todoCheckbox)
                .frame(width: width, height: height)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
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
    private let hideTouchTarget = CGFloat(AgendaWidgetItem.hideTargetSize)

    private var completionWidth: CGFloat { large ? 40 : 32 }

    private func detailWidth(for item: AgendaWidgetItem, in width: CGFloat) -> Double {
        if #available(iOSApplicationExtension 17.0, *) {
            return Double(max(0, width - completionWidth - (item.completionToken == nil ? 0 : hideTouchTarget)))
        }
        return Double(width)
    }

    var body: some View {
        let destination = URL(string: "chickenday://agenda")
        let background = colorScheme == .dark ? Color.black : Color.white
        if #available(iOSApplicationExtension 17.0, *) {
            layout.containerBackground(for: .widget) { background }.widgetURL(destination)
        } else {
            layout.background(background).widgetURL(
                family == .systemSmall && !entry.unavailable ? URL(string: "chickenday://agenda?action=add") : destination
            )
        }
    }

    private var layout: some View {
        GeometryReader { geometry in
            let sections = visibleSections(width: geometry.size.width,
                                           height: geometry.size.height - headerHeight - headerGap)
            VStack(alignment: .leading, spacing: 0) {
                header
                if sections.isEmpty {
                    Text(WidgetLanguage.text(entry.unavailable ? "待办数据不可用，请打开应用刷新" : "暂无待办事项"))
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
                            ForEach(section.rows) { row in
                                if row.id != section.rows.first?.id {
                                    divider(overdue: false).padding(.leading, 26)
                                }
                                todoRow(row)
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
            Text(WidgetLanguage.text(entry.completionIssue?.messageKey ?? "待办事项"))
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
                .font(.system(size: section.isOverdue ? (large ? 16 : 14) : (large ? 14 : 12), weight: .medium))
                .foregroundStyle(section.isOverdue ? WidgetColors.todoOverdue : WidgetColors.todoSecondary)
            Spacer(minLength: 0)
            Text("共 \(section.totalCount) 项")
                .font(.system(size: large ? 14 : 12))
                .foregroundStyle(WidgetColors.todoSecondary)
        }
        .lineLimit(1)
        .frame(height: sectionTitleHeight)
    }

    private func todoRow(_ row: AgendaWidgetItem.Row) -> some View {
        let item = row.item
        let rowHeight = CGFloat(row.height)
        return HStack(spacing: 0) {
            if #available(iOS 17.0, *) {
                // WidgetKit displays the toggled value while the intent commits the change.
                Toggle(isOn: item.completed, intent: AgendaWidgetCompletionIntent(
                    todoID: item.id, completed: !item.completed, completionToken: item.completionToken ?? ""
                )) {
                    Text(item.title)
                }
                .toggleStyle(AgendaCompletionStyle(large: large, width: completionWidth, height: rowHeight))
                .accessibilityLabel(item.completed ? "撤销完成" : "完成待办")
            }
            todoDetailLink(row)
            if #available(iOS 17.0, *), let token = item.completionToken {
                Button(intent: HideCompletedAgendaWidgetItemIntent(completionToken: token)) {
                    Image(systemName: "trash")
                        .font(.system(size: large ? 17 : 15))
                        .foregroundStyle(WidgetColors.todoSecondary)
                        // Preserve the original trailing glyph center while expanding its hit area.
                        .frame(width: 44, height: 44)
                        .frame(width: hideTouchTarget, height: hideTouchTarget, alignment: .trailing)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel("从小组件隐藏已完成待办")
            }
        }
        .frame(height: rowHeight)
    }

    private func todoDetailLink(_ row: AgendaWidgetItem.Row) -> some View {
        let item = row.item
        return Link(destination: URL(string: "chickenday://agenda?todo=\(item.id)")!) {
            HStack(spacing: 8) {
                VStack(alignment: .leading, spacing: 1) {
                    Text(item.title)
                        .font(.system(size: large ? 16 : 14))
                        .lineLimit(row.titleLimit)
                        .foregroundStyle(item.completed ? WidgetColors.todoSecondary : Color.primary)
                        .strikethrough(item.completed)
                    if row.columnWidth == 0 {
                        ForEach(row.details) { detail in
                            metadataLine(detail, locationLimit: row.locationLimit)
                        }
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                if row.columnWidth > 0 {
                    VStack(alignment: .leading, spacing: 2) {
                        ForEach(row.details) { detail in
                            metadataLine(detail, locationLimit: row.locationLimit)
                        }
                    }
                    .frame(width: CGFloat(row.columnWidth), alignment: .leading)
                }
            }
            .frame(height: CGFloat(row.height))
            .contentShape(Rectangle())
        }
    }

    private func metadataLine(_ detail: AgendaWidgetItem.Detail, locationLimit: Int) -> some View {
        HStack(alignment: .firstTextBaseline, spacing: 4) {
            Image(systemName: detail.icon)
                .font(.system(size: large ? 12 : 10))
                .frame(width: large ? 16 : 14)
            Text(detail.text)
                .font(.system(size: large ? 13 : 11))
                .lineLimit(detail.icon == "location" ? locationLimit : 1)
                .minimumScaleFactor(detail.icon == "location" ? 1 : 0.8)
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
        let rows: [AgendaWidgetItem.Row]
    }

    private func visibleSections(width: CGFloat, height: CGFloat) -> [VisibleSection] {
        var remaining = height
        var visible: [VisibleSection] = []
        for section in entry.sections {
            let spacing: CGFloat = visible.last.map { $0.section.isOverdue || section.isOverdue ? 4 : 3 } ?? 0
            let available = remaining - sectionTitleHeight - spacing
            var rows: [AgendaWidgetItem.Row] = []
            var used: CGFloat = 0
            for item in section.items {
                let linkWidth = detailWidth(for: item, in: width)
                let room = available - used - (rows.isEmpty ? 0 : 1)
                let full = item.row(large: large, small: family == .systemSmall, width: linkWidth)
                guard CGFloat(full.height) <= room else {
                    let tight = item.row(large: large, small: family == .systemSmall, width: linkWidth, condensed: true)
                    if CGFloat(tight.height) <= room {
                        rows.append(tight)
                        used = available
                    }
                    break
                }
                used += CGFloat(full.height) + (rows.isEmpty ? 0 : 1)
                rows.append(full)
            }
            guard !rows.isEmpty else { break }
            visible.append(VisibleSection(section: section, rows: rows))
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
    var refresh: CourseWidgetRefreshFeedback.Phase? = nil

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
        let feedback = context.isPreview ? nil : CourseWidgetRefreshFeedback.load(from: CourseWidgetRefreshStore.file, now: now)
        let snapshot = loadSnapshot() ?? (context.isPreview ? preview(on: now, calendar: calendar) : nil)
        completion(ScheduleEntry(date: now, calendar: calendar, snapshot: snapshot,
                                 refresh: feedback?.visible(at: now, snapshotAvailable: snapshot != nil)))
    }

    func getTimeline(in context: Context, completion: @escaping (Timeline<ScheduleEntry>) -> Void) {
        let now = Date()
        let calendar = WidgetDate.calendar()
        // The app publishes the terminal receipt after its atomic snapshot
        // write. Read in that order to avoid pairing an old file with success.
        let feedback = CourseWidgetRefreshFeedback.load(from: CourseWidgetRefreshStore.file, now: now)
        let snapshot = loadSnapshot()
        var dates = Set(snapshot?.timelineDates(after: now, calendar: calendar) ?? [now])
        dates.formUnion(feedback?.transitions(after: now) ?? [])
        let entries = dates.sorted().map {
            ScheduleEntry(date: $0, calendar: calendar, snapshot: snapshot,
                          refresh: feedback?.visible(at: $0, snapshotAvailable: snapshot != nil))
        }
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
