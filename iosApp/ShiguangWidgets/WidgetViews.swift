import SwiftUI
import WidgetKit

enum WidgetColors {
    static let background = Color.white
    static let courseTitle = Color.primary
    static let courseSecondary = Color.secondary
    static let courseHint = Color.secondary
    static let courseDivider = Color.primary.opacity(0.12)
    static let todoSecondary = Color(widgetRGB: 0x8C8C8C)
    static let todoDivider = Color.primary.opacity(0.10)
    static let todoOverdue = Color(widgetRGB: 0xEFA0A7)
    static let todoOverdueDivider = Color(widgetRGB: 0xF5CDD1)
    static let todoCheckbox = Color.secondary.opacity(0.65)
    static let todoAccent = Color(widgetRGB: 0x3282DF)
}

private extension Color {
    init(widgetRGB: UInt32) {
        self.init(
            .sRGB,
            red: Double((widgetRGB >> 16) & 0xff) / 255,
            green: Double((widgetRGB >> 8) & 0xff) / 255,
            blue: Double(widgetRGB & 0xff) / 255
        )
    }
}

struct CourseWidgetSurface: ViewModifier {
    @Environment(\.colorScheme) private var colorScheme

    @ViewBuilder
    func body(content: Content) -> some View {
        let background = colorScheme == .dark ? Color.black : WidgetColors.background
        if #available(iOSApplicationExtension 17.0, *) {
            content.containerBackground(for: .widget) { background }
        } else {
            content.background(background)
        }
    }
}

struct WidgetCloudSyncControl: View {
    static let width: CGFloat = 28
    let family: WidgetFamily
    var smallLink = false

    var body: some View {
        if family == .systemSmall && !smallLink {
            icon
        } else {
            Link(destination: URL(string: "chickenday://sync")!) { icon }
        }
    }

    private var icon: some View {
        Image(systemName: "arrow.triangle.2.circlepath")
            .font(.system(size: 13, weight: .medium))
            .foregroundStyle(.secondary)
            .frame(width: Self.width, height: 24)
            .accessibilityLabel("云端同步")
    }
}

struct ScheduleWidgetView: View {
    @Environment(\.widgetFamily) private var family
    let entry: ScheduleEntry
    let layout: WidgetLayout

    var body: some View {
        contents
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
            .overlay(alignment: .topTrailing) {
                WidgetCloudSyncControl(family: family).offset(y: -4)
            }
            .padding(.horizontal, layout == .doubleDays ? 14 : 12)
            .padding(.vertical, layout == .doubleDays ? 10 : 12)
            .modifier(CourseWidgetSurface())
            .widgetURL(URL(string: family == .systemSmall ? "chickenday://sync/schedule" : "chickenday://schedule"))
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
                .padding(.trailing, WidgetCloudSyncControl.width)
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
            WidgetHeading(title: isPreview ? "明日预告" : LocalizedStringKey(entry.date.formatted(.dateTime.weekday(.wide).locale(WidgetLanguage.locale))), week: week)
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

    var body: some View {
        let isPreview = layout == .vertical && !entry.today.hasClasses && !entry.tomorrow.all.isEmpty
        let courses = isPreview ? entry.tomorrow.all : entry.today.remaining
        let weekday = entry.date.formatted(.dateTime.weekday(.wide).locale(WidgetLanguage.locale))
        let rowHeight: CGFloat = 24
        let rowSpacing: CGFloat = 4

        GeometryReader { geometry in
            let availableRows = max(0, Int((geometry.size.height - 27 + rowSpacing) / (rowHeight + rowSpacing)))
            VStack(alignment: .leading, spacing: rowSpacing) {
                HStack(spacing: 4) {
                    if isPreview {
                        Text("明日预告").font(.system(size: 14, weight: .semibold))
                    } else {
                        Text("第 \(week) 周  \(weekday)").font(.system(size: 14, weight: .semibold))
                    }
                    Spacer(minLength: 2)
                    if !courses.isEmpty {
                        Text(isPreview ? "明天有 \(courses.count) 节课" : "今日还有 \(courses.count) 节课")
                            .font(.caption2).foregroundStyle(.secondary)
                    }
                }
                .lineLimit(1)
                .frame(height: 20)
                .padding(.trailing, WidgetCloudSyncControl.width)
                if courses.isEmpty {
                    WidgetStatus(title: todayEmptyTitle(hasClasses: entry.today.hasClasses))
                } else {
                    ForEach(courses.prefix(availableRows)) { course in
                        CourseRow(course: course, snapshot: entry.snapshot, narrow: false)
                            .frame(height: rowHeight)
                    }
                }
            }
        }
    }
}

private struct DoubleDaysView: View {
    @Environment(\.colorScheme) private var colorScheme
    let entry: ScheduleEntry
    let week: Int

    var body: some View {
        let today = entry.today
        let tomorrow = entry.tomorrow

        VStack(spacing: 3) {
            Text("第 \(week) 周")
                .font(.system(size: 10))
                .foregroundStyle(WidgetColors.courseSecondary)
                .frame(maxWidth: .infinity, alignment: .trailing)
                .padding(.trailing, WidgetCloudSyncControl.width)
            HStack(alignment: .top, spacing: 8) {
                dayColumn(
                    "今天",
                    date: entry.date,
                    courses: today.remaining,
                    count: "剩余 \(today.remaining.count) 节",
                    emptyTitle: today.hasClasses ? "今日课程已结束" : "无课程"
                )
                Rectangle()
                    .fill(WidgetColors.courseDivider)
                    .frame(width: 1)
                    .padding(.vertical, 8)
                dayColumn(
                    "明天",
                    date: entry.tomorrowDate,
                    courses: tomorrow.all,
                    count: "共有 \(tomorrow.all.count) 节",
                    emptyTitle: tomorrow == .expired ? "待更新" : "无课程"
                )
            }
        }
    }

    private func dayColumn(
        _ title: String,
        date: Date,
        courses: [CourseSnapshot],
        count: LocalizedStringKey,
        emptyTitle: LocalizedStringKey
    ) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack(alignment: .firstTextBaseline, spacing: 4) {
                Text("\(WidgetLanguage.text(title)) \(WidgetDate.courseWidgetLabel(date, calendar: entry.calendar))")
                    .font(.system(size: 11, weight: .semibold))
                    .foregroundStyle(WidgetColors.courseSecondary)
                    .minimumScaleFactor(0.8)
                Spacer(minLength: 0)
                if !courses.isEmpty {
                    Text(count)
                        .font(.system(size: 8))
                        .foregroundStyle(WidgetColors.courseHint)
                        .fixedSize()
                }
            }
            .lineLimit(1)
            if courses.isEmpty {
                Text(emptyTitle)
                    .font(.system(size: 12))
                    .foregroundStyle(WidgetColors.courseHint)
                    .multilineTextAlignment(.center)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else {
                VStack(spacing: 2) {
                    doubleDayCourse(courses[0])
                    Rectangle()
                        .fill(courses.count > 1 ? WidgetColors.courseDivider : Color.clear)
                        .frame(height: 1)
                        .padding(.horizontal, 6)
                    if courses.count > 1 {
                        doubleDayCourse(courses[1])
                    } else {
                        Color.clear.frame(maxWidth: .infinity, maxHeight: .infinity)
                    }
                }
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
    }

    private func doubleDayCourse(_ course: CourseSnapshot) -> some View {
        HStack(spacing: 6) {
            RoundedRectangle(cornerRadius: 2)
                .fill(courseColor(course, in: entry.snapshot, scheme: colorScheme))
                .frame(width: 4)
                .padding(.vertical, 2)
            VStack(alignment: .leading, spacing: 1) {
                let time = course.timeRange.replacingOccurrences(of: "–", with: "-")
                HStack(spacing: 4) {
                    Text(course.narrowDisplayName)
                        .font(.system(size: 12, weight: .semibold))
                        .foregroundStyle(WidgetColors.courseTitle)
                        .lineLimit(1)
                    Spacer(minLength: 0)
                    if course.narrowInfo.isEmpty && !time.isEmpty { doubleDayTime(time) }
                }
                if !course.narrowInfo.isEmpty {
                    HStack(spacing: 4) {
                        Text(course.narrowInfo)
                            .font(.system(size: 10))
                            .foregroundStyle(WidgetColors.courseSecondary)
                            .lineLimit(1)
                        Spacer(minLength: 0)
                        if !time.isEmpty { doubleDayTime(time) }
                    }
                }
                if !course.narrowTeacher.isEmpty {
                    Text(course.narrowTeacher)
                        .font(.system(size: 9))
                        .foregroundStyle(WidgetColors.courseHint)
                        .lineLimit(1)
                }
            }
        }
        .padding(4)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
        .accessibilityElement(children: .combine)
    }

    private func doubleDayTime(_ text: String) -> some View {
        Text(text)
            .font(.system(size: 10))
            .foregroundStyle(WidgetColors.courseSecondary)
            .monospacedDigit()
            .lineLimit(1)
            .fixedSize(horizontal: true, vertical: false)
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
                if course.narrowInfo.isEmpty && !course.timeRange.isEmpty {
                    timeText
                }
            }
            if !course.narrowInfo.isEmpty {
                HStack(spacing: 3) {
                    Text(course.narrowInfo)
                        .font(.system(size: 9))
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                        .layoutPriority(1)
                    Spacer(minLength: 0)
                    if !course.timeRange.isEmpty { timeText }
                }
                if !course.narrowTeacher.isEmpty {
                    Text(course.narrowTeacher)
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
        .padding(.trailing, WidgetCloudSyncControl.width)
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
