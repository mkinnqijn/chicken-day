import AppIntents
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
        if #available(iOSApplicationExtension 17.0, *) {
            // Refresh silently in place on iOS 17+ instead of forcing the app to open.
            Button(intent: CourseWidgetRefreshIntent()) {
                icon.invalidatableContent()
            }
            .buttonStyle(.plain)
            .accessibilityLabel("云端同步")
        } else if family == .systemSmall && !smallLink {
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

private struct CourseWidgetSyncControl: View {
    let family: WidgetFamily
    let phase: CourseWidgetRefreshFeedback.Phase?

    var body: some View {
        if #available(iOSApplicationExtension 17.0, *) {
            Button(intent: CourseWidgetRefreshIntent()) {
                label.invalidatableContent()
            }
            .buttonStyle(.plain)
            .accessibilityLabel(Text(description))
            .accessibilityIdentifier("course-widget-sync")
        } else if family != .systemSmall {
            Link(destination: URL(string: "chickenday://sync/schedule")!) { label }
                .accessibilityLabel("打开课程表并刷新")
        }
        // iOS 16 small widgets have a single URL. Do not draw a fake button.
    }

    private var label: some View {
        Image(systemName: "arrow.triangle.2.circlepath")
            .font(.system(size: 13, weight: .medium))
            .foregroundStyle(.secondary)
            .frame(width: WidgetCloudSyncControl.width, height: 24)
            .overlay(alignment: .bottomTrailing) {
                if let phase {
                    Image(systemName: badge(phase))
                        .font(.system(size: 10, weight: .semibold))
                        .symbolRenderingMode(.monochrome)
                        .foregroundStyle(phase == .failed ? Color.red : Color.accentColor)
                }
            }
            .frame(width: 40, height: 40)
            .contentShape(Rectangle())
    }

    private func badge(_ phase: CourseWidgetRefreshFeedback.Phase) -> String {
        switch phase {
        case .working: "clock.fill"
        case .synced: "checkmark.circle.fill"
        case .localOnly: "iphone"
        case .failed: "exclamationmark.circle.fill"
        }
    }

    private var description: LocalizedStringKey {
        switch phase {
        case .none: "云端同步"
        case .working: "正在同步课程表"
        case .synced: "课程表已同步，点按可再同步"
        case .localOnly: "仅刷新本机课表，未同步云端"
        case .failed: "课程表未能同步，点按重试"
        }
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
                // Keep the original 28 × 24 icon slot; enlarge only its hit area.
                CourseWidgetSyncControl(family: family, phase: entry.refresh)
                    .frame(width: WidgetCloudSyncControl.width, height: 24)
                    .offset(y: -4)
            }
            .padding(.horizontal, layout == .doubleDays ? 14 : 12)
            .padding(.vertical, layout == .doubleDays ? 10 : 12)
            .modifier(CourseWidgetSurface())
            .widgetURL(URL(string: "chickenday://schedule"))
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

        VStack(alignment: .leading, spacing: 8) {
            HStack(alignment: .firstTextBaseline, spacing: 3) {
                if isPreview {
                    Text("明日预告").font(.system(size: 11, weight: .bold))
                } else {
                    Text(entry.date.formatted(.dateTime.weekday(.abbreviated).locale(WidgetLanguage.locale)))
                        .font(.system(size: 11, weight: .bold))
                }
                if !courses.isEmpty {
                    let count: LocalizedStringKey = isPreview ? "共 \(courses.count) 节" : "剩余 \(courses.count) 节"
                    Text(count).font(.system(size: 8))
                }
                Spacer(minLength: 0)
                Text("第 \(week) 周").font(.system(size: 10))
            }
            .foregroundStyle(WidgetColors.courseSecondary)
            .lineLimit(1)
            .minimumScaleFactor(0.75)
            .padding(.trailing, WidgetCloudSyncControl.width)
            if courses.isEmpty {
                WidgetStatus(title: todayEmptyTitle(hasClasses: entry.today.hasClasses))
            } else {
                FixedCourseSlots(courses: courses, snapshot: entry.snapshot, compact: true)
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
        VStack(alignment: .leading, spacing: 4) {
            HStack(spacing: 4) {
                if isPreview {
                    Text("明日预告").font(.system(size: 14, weight: .semibold))
                } else {
                    Text("第 \(week) 周  \(weekday)").font(.system(size: 14, weight: .semibold))
                }
                Spacer(minLength: 2)
                if !courses.isEmpty {
                    let summary: LocalizedStringKey = isPreview
                        ? "明天有 \(courses.count) 节课" : "今日还有 \(courses.count) 节课"
                    Text(summary).font(.caption2).foregroundStyle(.secondary)
                }
            }
            .lineLimit(1)
            .frame(height: 20)
            .padding(.trailing, WidgetCloudSyncControl.width)
            if courses.isEmpty {
                WidgetStatus(title: todayEmptyTitle(hasClasses: entry.today.hasClasses))
            } else if layout == .vertical {
                GeometryReader { geometry in
                    let metrics = CourseListMetrics(height: Double(geometry.size.height), count: courses.count)
                    VStack(spacing: 0) {
                        ForEach(courses.prefix(metrics.visibleCount)) { course in
                            if course.id != courses.first?.id {
                                WidgetColors.courseDivider
                                    .frame(height: CGFloat(CourseListMetrics.dividerHeight))
                                    .padding(.horizontal, 6)
                            }
                            VerticalCourseRow(course: course, snapshot: entry.snapshot)
                                .frame(height: CGFloat(metrics.rowHeight))
                        }
                    }
                }
            } else {
                GeometryReader { geometry in
                    let availableRows = max(0, Int((geometry.size.height + 4) / 28))
                    VStack(spacing: 4) {
                        ForEach(courses.prefix(availableRows)) { course in
                            TodayCourseRow(course: course, snapshot: entry.snapshot)
                                .frame(height: 24)
                        }
                    }
                }
            }
        }
    }
}

private struct VerticalCourseRow: View {
    let course: CourseSnapshot
    let snapshot: ScheduleSnapshot?
    @Environment(\.colorScheme) private var colorScheme

    var body: some View {
        HStack(spacing: 6) {
            RoundedRectangle(cornerRadius: 2)
                .fill(courseColor(course, in: snapshot, scheme: colorScheme))
                .frame(width: 4, height: 32)
            if !course.timeRange.isEmpty {
                VStack(spacing: 2) {
                    if !course.startLabel.isEmpty { Text(course.startLabel) }
                    if !course.endLabel.isEmpty { Text(course.endLabel).foregroundStyle(.secondary) }
                }
                .font(.system(size: 10.5, weight: .bold))
                .monospacedDigit()
                .fixedSize(horizontal: true, vertical: false)
                .padding(.trailing, 2)
            }
            VStack(alignment: .leading, spacing: 1) {
                Text(course.fullDisplayName).font(.system(size: 13, weight: .bold))
                if !course.locationText.isEmpty {
                    Text(course.locationText).font(.system(size: 10)).foregroundStyle(.secondary)
                }
                if !course.teacherText.isEmpty {
                    Text(course.teacherText).font(.system(size: 9)).foregroundStyle(WidgetColors.courseHint)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .lineLimit(1)
        .padding(.horizontal, 4)
        .accessibilityElement(children: .combine)
    }
}

private struct DoubleDaysView: View {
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
                FixedCourseSlots(courses: courses, snapshot: entry.snapshot, compact: false)
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
    }
}

// Both Android compact and double-day widgets reserve the second slot, even with one course.
private struct FixedCourseSlots: View {
    let courses: [CourseSnapshot]
    let snapshot: ScheduleSnapshot?
    let compact: Bool
    @Environment(\.colorScheme) private var colorScheme

    var body: some View {
        GeometryReader { geometry in
            let hasSecond = courses.count > 1
            let slotHeight = max(0, (geometry.size.height - (hasSecond ? 5 : 0)) / 2)
            VStack(alignment: .leading, spacing: 0) {
                ForEach(0..<2) { index in
                    if index == 1 && hasSecond {
                        WidgetColors.courseDivider
                            .frame(height: 1)
                            .padding(.horizontal, 6)
                            .padding(.vertical, 2)
                    }
                    Group {
                        if courses.indices.contains(index) {
                            courseRow(courses[index])
                        } else {
                            Color.clear.accessibilityHidden(true)
                        }
                    }
                    .frame(height: slotHeight)
                }
            }
        }
    }

    private func courseRow(_ course: CourseSnapshot) -> some View {
        HStack(spacing: 6) {
            RoundedRectangle(cornerRadius: 2)
                .fill(courseColor(course, in: snapshot, scheme: colorScheme))
                .frame(width: 4)
                .padding(.vertical, 2)
            VStack(alignment: .leading, spacing: 1) {
                let time = course.timeRange.replacingOccurrences(of: "–", with: "-")
                HStack(spacing: 4) {
                    Text(course.narrowDisplayName)
                        .font(.system(size: 12, weight: .semibold))
                        .foregroundStyle(WidgetColors.courseTitle)
                        .lineLimit(1)
                        .frame(maxWidth: .infinity, alignment: .leading)
                    if course.narrowInfo.isEmpty && !time.isEmpty { timeLabel(time) }
                }
                if !course.narrowInfo.isEmpty {
                    HStack(spacing: 4) {
                        Text(course.narrowInfo)
                            .font(.system(size: 10))
                            .foregroundStyle(WidgetColors.courseSecondary)
                            .lineLimit(1)
                            .frame(maxWidth: .infinity, alignment: .leading)
                        if !time.isEmpty { timeLabel(time) }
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
        .padding([.horizontal, .top], 4)
        .padding(.bottom, compact ? 2 : 4)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
        .accessibilityElement(children: .combine)
    }

    private func timeLabel(_ text: String) -> some View {
        Text(text)
            .font(.system(size: 10))
            .foregroundStyle(WidgetColors.courseSecondary)
            .monospacedDigit()
            .lineLimit(1)
            .fixedSize(horizontal: true, vertical: false)
    }
}

private struct TodayCourseRow: View {
    let course: CourseSnapshot
    let snapshot: ScheduleSnapshot?
    @Environment(\.colorScheme) private var colorScheme

    var body: some View {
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
            if !course.timeRange.isEmpty {
                Text(course.timeRange)
                    .font(.system(size: 9))
                    .monospacedDigit()
                    .lineLimit(1)
                    .fixedSize(horizontal: true, vertical: false)
                    .foregroundStyle(.secondary)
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
