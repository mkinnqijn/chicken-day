import SwiftUI
import UIKit
import WidgetKit

struct ScheduleWidgetView: View {
    let entry: ScheduleEntry
    let layout: WidgetLayout

    @ViewBuilder
    var body: some View {
        if #available(iOS 17.0, *) {
            card.containerBackground(for: .widget) { Color(uiColor: .systemBackground) }
        } else {
            card.padding(12).background(Color(uiColor: .systemBackground))
        }
    }

    private var card: some View {
        contents
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
            .widgetURL(URL(string: "shiguangschedule://schedule"))
    }

    @ViewBuilder
    private var contents: some View {
        switch entry.today {
        case .unconfigured:
            WidgetStatus(title: "打开课程表", subtitle: "完成课表设置后同步")
        case .expired:
            WidgetStatus(title: "打开课程表", subtitle: "更新小组件数据")
        case .vacation:
            WidgetStatus(title: "假期中", subtitle: "期待新学期")
        case .schoolDay(let week, _, _):
            switch layout {
            case .next:
                NextCourseView(entry: entry)
            case .compact:
                CompactCoursesView(entry: entry, week: week)
            case .today, .vertical:
                WideCoursesView(entry: entry, layout: layout, week: week)
            case .doubleDays:
                DoubleDaysView(entry: entry, week: week)
            }
        }
    }
}

private struct NextCourseView: View {
    let entry: ScheduleEntry
    @Environment(\.colorScheme) private var colorScheme

    var body: some View {
        if let course = entry.today.remaining.first {
            let inProgress = WidgetDate.isInProgress(course, at: entry.date, calendar: entry.calendar)
            let marker = courseColor(course, in: entry.snapshot, scheme: colorScheme)
            VStack(alignment: .leading, spacing: 4) {
                HStack(alignment: .firstTextBaseline, spacing: 3) {
                    Text(inProgress ? "正在上课" : "下一节")
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                    Spacer(minLength: 0)
                    Text("剩余 \(entry.today.remaining.count) 节")
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }
                Text(course.narrowDisplayName)
                    .font(.system(size: 16, weight: .bold))
                    .lineLimit(2)
                Spacer(minLength: 2)
                CourseMetadata(course: course)
            }
            .padding(.leading, 8)
            .background(alignment: .leading) {
                RoundedRectangle(cornerRadius: 2).fill(marker).frame(width: 3)
            }
        } else {
            WidgetStatus(title: todayEmptyTitle(hasClasses: entry.today.hasClasses))
        }
    }
}

private struct CompactCoursesView: View {
    let entry: ScheduleEntry
    let week: Int

    var body: some View {
        let todayCourses = entry.today.remaining
        let tomorrowCourses = entry.tomorrow.all
        let isPreview = todayCourses.isEmpty && !tomorrowCourses.isEmpty
        let courses = isPreview ? tomorrowCourses : todayCourses

        VStack(alignment: .leading, spacing: 4) {
            WidgetHeading(title: isPreview ? "明日预览" : "今日课程", week: week)
            if courses.isEmpty {
                WidgetStatus(title: todayEmptyTitle(hasClasses: entry.today.hasClasses))
            } else {
                FixedCourseSlots(courses: courses, snapshot: entry.snapshot, height: 34)
                if isPreview {
                    Text("共 \(courses.count) 节")
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                } else {
                    Text("剩余 \(courses.count) 节")
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                }
            }
        }
    }
}

private struct WideCoursesView: View {
    let entry: ScheduleEntry
    let layout: WidgetLayout
    let week: Int
    @Environment(\.widgetFamily) private var family

    var body: some View {
        let isPreview = layout == .vertical && !entry.today.hasClasses && !entry.tomorrow.all.isEmpty
        let courses = isPreview ? entry.tomorrow.all : entry.today.remaining
        let maxRows = family == .systemLarge ? 6 : 3

        GeometryReader { geometry in
            let availableRows = max(1, Int((geometry.size.height - 33) / 28))
            VStack(alignment: .leading, spacing: 4) {
                WidgetHeading(
                    title: isPreview ? "明日预览" : (layout == .vertical ? "课程列表" : "今日课程"),
                    week: week
                )
                if courses.isEmpty {
                    WidgetStatus(title: todayEmptyTitle(hasClasses: entry.today.hasClasses))
                } else {
                    ForEach(courses.prefix(min(availableRows, maxRows))) { course in
                        CourseRow(course: course, snapshot: entry.snapshot, narrow: false)
                            .frame(height: 24)
                    }
                    Spacer(minLength: 0)
                    if isPreview {
                        Text("共 \(courses.count) 节")
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                    } else {
                        Text("剩余 \(courses.count) 节")
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                    }
                }
            }
        }
    }
}

private struct DoubleDaysView: View {
    let entry: ScheduleEntry
    let week: Int
    @Environment(\.widgetFamily) private var family

    var body: some View {
        let today = entry.today
        let tomorrow = entry.tomorrow
        let slotHeight: CGFloat = family == .systemLarge ? 50 : 30

        VStack(alignment: .leading, spacing: 4) {
            WidgetHeading(title: "今明课表", week: week)
            HStack(alignment: .top, spacing: 8) {
                dayColumn(
                    "今天",
                    date: entry.date,
                    courses: today.remaining,
                    emptyTitle: todayEmptyTitle(hasClasses: today.hasClasses),
                    slotHeight: slotHeight
                )
                Divider()
                dayColumn(
                    "明天",
                    date: entry.tomorrowDate,
                    courses: tomorrow.all,
                    emptyTitle: tomorrow == .expired ? "待更新" : "无课程",
                    slotHeight: slotHeight
                )
            }
        }
    }

    private func dayColumn(
        _ title: LocalizedStringKey,
        date: Date,
        courses: [CourseSnapshot],
        emptyTitle: LocalizedStringKey,
        slotHeight: CGFloat
    ) -> some View {
        let dateKey = WidgetDate.dayKey(date, calendar: entry.calendar)
        return VStack(alignment: .leading, spacing: 3) {
            HStack(spacing: 3) {
                Text(title).font(.caption.weight(.semibold))
                Text(String(dateKey.suffix(5))).font(.caption2).foregroundStyle(.secondary)
                Spacer(minLength: 0)
                if !courses.isEmpty {
                    Text("\(courses.count) 节").font(.caption2).foregroundStyle(.secondary)
                }
            }
            .lineLimit(1)
            if courses.isEmpty {
                Text(emptyTitle)
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .multilineTextAlignment(.center)
                    .frame(maxWidth: .infinity)
                    .frame(height: slotHeight * 2 + 3)
            } else {
                FixedCourseSlots(courses: courses, snapshot: entry.snapshot, height: slotHeight)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

private struct FixedCourseSlots: View {
    let courses: [CourseSnapshot]
    let snapshot: ScheduleSnapshot?
    let height: CGFloat

    var body: some View {
        VStack(alignment: .leading, spacing: 3) {
            ForEach(0..<2) { index in
                Group {
                    if courses.indices.contains(index) {
                        CourseRow(course: courses[index], snapshot: snapshot, narrow: true)
                    } else {
                        Color.clear.accessibilityHidden(true)
                    }
                }
                .frame(height: height)
            }
        }
    }
}

private struct CourseRow: View {
    let course: CourseSnapshot
    let snapshot: ScheduleSnapshot?
    let narrow: Bool
    @Environment(\.colorScheme) private var colorScheme

    var body: some View {
        Group {
            if narrow {
                narrowRow
            } else {
                wideRow
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
        .padding(.leading, 6)
        .background(alignment: .leading) {
            RoundedRectangle(cornerRadius: 2)
                .fill(courseColor(course, in: snapshot, scheme: colorScheme))
                .frame(width: 3)
        }
        .accessibilityElement(children: .combine)
    }

    private var narrowRow: some View {
        VStack(alignment: .leading, spacing: 0) {
            HStack(spacing: 3) {
                Text(course.narrowDisplayName)
                    .font(.system(size: 11, weight: .semibold))
                    .lineLimit(1)
                    .layoutPriority(1)
                Spacer(minLength: 0)
                if course.locationText.isEmpty && course.teacherText.isEmpty && !course.timeRange.isEmpty {
                    timeText
                }
            }
            if !course.locationText.isEmpty || !course.teacherText.isEmpty {
                HStack(spacing: 3) {
                    Text(course.locationText.isEmpty ? course.teacherText : course.locationText)
                        .font(.system(size: 9))
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                        .layoutPriority(1)
                    Spacer(minLength: 0)
                    if !course.timeRange.isEmpty { timeText }
                }
                if !course.locationText.isEmpty && !course.teacherText.isEmpty {
                    Text(course.teacherText)
                        .font(.system(size: 9))
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }
            }
        }
    }

    private var wideRow: some View {
        HStack(spacing: 6) {
            VStack(alignment: .leading, spacing: 0) {
                Text(course.fullDisplayName)
                    .font(.system(size: 11, weight: .semibold))
                    .lineLimit(1)
                HStack(spacing: 6) {
                    if !course.locationText.isEmpty {
                        Text(course.locationText).lineLimit(1).layoutPriority(1)
                    }
                    if !course.teacherText.isEmpty {
                        Text(course.teacherText).lineLimit(1)
                    }
                }
                .font(.system(size: 9))
                .foregroundStyle(.secondary)
            }
            Spacer(minLength: 0)
            if !course.timeRange.isEmpty { timeText.fixedSize(horizontal: true, vertical: false) }
        }
    }

    private var timeText: some View {
        Text(course.timeRange)
            .font(.system(size: 9))
            .monospacedDigit()
            .lineLimit(1)
            .foregroundStyle(.secondary)
    }
}

private struct CourseMetadata: View {
    let course: CourseSnapshot

    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            if !course.timeRange.isEmpty {
                Text(course.timeRange).monospacedDigit().lineLimit(1)
            }
            if !course.locationText.isEmpty {
                Label(course.locationText, systemImage: "mappin").lineLimit(1)
            }
            if !course.teacherText.isEmpty {
                Label(course.teacherText, systemImage: "person").lineLimit(1)
            }
        }
        .font(.system(size: 10))
        .foregroundStyle(.secondary)
    }
}

private struct WidgetHeading: View {
    let title: LocalizedStringKey
    let week: Int

    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: 4) {
            Text(title).font(.system(size: 12, weight: .bold)).lineLimit(1)
            Spacer(minLength: 0)
            Text("第 \(week) 周")
                .font(.caption2)
                .foregroundStyle(.secondary)
                .lineLimit(1)
        }
    }
}

private struct WidgetStatus: View {
    let title: LocalizedStringKey
    var subtitle: LocalizedStringKey? = nil

    var body: some View {
        VStack(spacing: 4) {
            Text(title).font(.system(size: 13, weight: .semibold))
            if let subtitle {
                Text(subtitle).font(.caption2).foregroundStyle(.secondary)
            }
        }
        .multilineTextAlignment(.center)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }
}

private func todayEmptyTitle(hasClasses: Bool) -> LocalizedStringKey {
    hasClasses ? "今日课程已结束" : "今日无课"
}

private func courseColor(_ course: CourseSnapshot, in snapshot: ScheduleSnapshot?, scheme: ColorScheme) -> Color {
    guard let argb = snapshot?.argb(for: course, dark: scheme == .dark) else { return .accentColor }
    return Color(
        .sRGB,
        red: Double((argb >> 16) & 0xff) / 255,
        green: Double((argb >> 8) & 0xff) / 255,
        blue: Double(argb & 0xff) / 255,
        opacity: Double((argb >> 24) & 0xff) / 255
    )
}
