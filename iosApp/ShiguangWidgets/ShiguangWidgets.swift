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

private struct TodoEntry: TimelineEntry {
    let date: Date
    let sections: [AgendaWidgetSection]
}

private struct TodoProvider: TimelineProvider {
    func placeholder(in context: Context) -> TodoEntry {
        let now = Date()
        let calendar = WidgetDate.calendar()
        let key = WidgetDate.dayKey(now, calendar: calendar)
        let item = AgendaWidgetItem(id: 1, title: "整理课程笔记", dueDate: key, endDate: key,
                                    startTime: nil, endTime: nil, completed: false, completedAt: nil)
        return TodoEntry(date: now, sections: AgendaWidgetSection.make(items: [item], at: now, calendar: calendar))
    }

    func getSnapshot(in context: Context, completion: @escaping (TodoEntry) -> Void) {
        completion(context.isPreview ? placeholder(in: context) : load(for: Date()))
    }

    func getTimeline(in context: Context, completion: @escaping (Timeline<TodoEntry>) -> Void) {
        let calendar = WidgetDate.calendar()
        let now = Date()
        let tomorrow = calendar.date(byAdding: .day, value: 1, to: calendar.startOfDay(for: now))
            ?? now.addingTimeInterval(24 * 3600)
        let nextUpdate = min(tomorrow, now.addingTimeInterval(15 * 60))
        completion(Timeline(entries: [load(for: now), load(for: tomorrow)], policy: .after(nextUpdate)))
    }

    private func load(for date: Date) -> TodoEntry {
        guard let group = Bundle.main.object(forInfoDictionaryKey: "ScheduleAppGroup") as? String,
              let directory = FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: group),
              let data = try? Data(contentsOf: directory.appendingPathComponent("todo-widget.json")),
              let todo = try? AgendaWidgetPayload.decode(data)
        else { return TodoEntry(date: date, sections: []) }
        return TodoEntry(date: date, sections: AgendaWidgetSection.make(items: todo.items, at: date,
                         calendar: WidgetDate.calendar(), showOverdue: todo.showOverdue, overdueLimit: todo.overdueLimit))
    }
}

private struct TodayTodoWidget: Widget {
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: "TodayTodoWidget", provider: TodoProvider()) { entry in
            TodoWidgetView(entry: entry)
        }
        .configurationDisplayName("今日待办")
        .description("在主屏幕查看今天、即将到期和已逾期的待办。")
        .supportedFamilies([.systemSmall, .systemMedium, .systemLarge])
    }
}

private struct TodoWidgetView: View {
    @Environment(\.widgetFamily) private var family
    @Environment(\.colorScheme) private var colorScheme
    let entry: TodoEntry

    private let accent = Color(red: 43 / 255, green: 127 / 255, blue: 1)
    private let overdue = Color(red: 251 / 255, green: 44 / 255, blue: 54 / 255)
    private var large: Bool { family == .systemLarge }
    private var background: Color {
        colorScheme == .dark ? Color(red: 27 / 255, green: 28 / 255, blue: 29 / 255) : .white
    }

    var body: some View {
        if #available(iOSApplicationExtension 17.0, *) {
            content.containerBackground(for: .widget) { background }
        } else {
            content.padding(12).background(background)
        }
    }

    private var content: some View {
        VStack(alignment: .leading, spacing: large ? 7 : 4) {
            HStack(spacing: 0) {
                Text("待办事项").font(.system(size: large ? 22 : 19, weight: .semibold))
                Spacer(minLength: 0)
                if family != .systemSmall {
                    Link(destination: URL(string: "chickenday://agenda?action=add")!) {
                        Image(systemName: "plus")
                            .font(.system(size: 16, weight: .medium))
                            .foregroundStyle(accent)
                            .frame(width: 30, height: 26)
                    }
                    .accessibilityLabel("添加新待办事项")
                }
            }
            if entry.sections.isEmpty {
                Text("暂无待办").font(.system(size: 14)).foregroundStyle(.secondary)
            }
            ForEach(visibleSections, id: \.section.id) { entry in
                let section = entry.section
                HStack {
                    Text(section.title)
                        .foregroundStyle(section.id.isEmpty ? overdue : Color.secondary)
                    Spacer(minLength: 0)
                    Text("\(section.items.filter { !$0.completed }.count)")
                        .foregroundStyle(.secondary)
                }
                .font(.system(size: large ? 14 : 12, weight: .medium))
                ForEach(entry.rows) { item in
                    Link(destination: URL(string: "chickenday://agenda?todo=\(item.id)")!) {
                        HStack(spacing: 8) {
                            Image(systemName: item.completed ? "checkmark.circle.fill" : "circle")
                                .font(.system(size: 20, weight: .medium))
                                .foregroundStyle(item.completed ? accent : Color.secondary.opacity(0.45))
                            Text(item.title)
                                .font(.system(size: large ? 16 : 14)).lineLimit(1)
                                .foregroundStyle(item.completed ? Color.secondary : Color.primary)
                                .strikethrough(item.completed)
                            Spacer(minLength: 0)
                            if family != .systemSmall, let start = item.startTime {
                                let time = item.endTime.map { String(start.prefix(5)) + "–" + String($0.prefix(5)) }
                                    ?? String(start.prefix(5))
                                Text(time).font(.system(size: large ? 14 : 12)).foregroundStyle(.secondary)
                            }
                        }
                        .frame(minHeight: large ? 30 : 24)
                    }
                    if item.id != entry.rows.last?.id { Divider().padding(.leading, 28) }
                }
            }
            Spacer(minLength: 0)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        .widgetURL(URL(string: "chickenday://agenda"))
    }

    private struct VisibleSection {
        let section: AgendaWidgetSection
        let rows: [AgendaWidgetItem]
    }

    private var visibleSections: [VisibleSection] {
        var remaining = large ? 6 : 2
        var visible: [VisibleSection] = []
        for section in entry.sections where remaining > 0 {
            let rows = Array(section.items.prefix(remaining))
            guard !rows.isEmpty else { continue }
            visible.append(VisibleSection(section: section, rows: rows))
            remaining -= rows.count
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
        case .doubleDays: "今明课表"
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
            ScheduleWidgetView(entry: entry, layout: layout)
        }
        .configurationDisplayName(Text(layout.title))
        .description(Text(layout.description))
        .supportedFamilies(layout.families)
    }
}
