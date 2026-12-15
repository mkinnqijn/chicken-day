import Foundation

enum WidgetLanguage {
    static var locale: Locale {
        guard let group = Bundle.main.object(forInfoDictionaryKey: "ScheduleAppGroup") as? String,
              let tag = UserDefaults(suiteName: group)?.string(forKey: "widget-language"), !tag.isEmpty else { return .current }
        return Locale(identifier: tag)
    }

    static func text(_ key: String) -> String {
        let tag = locale.identifier.replacingOccurrences(of: "_", with: "-").lowercased()
        let code = tag.hasPrefix("en") ? "en" : (tag.contains("hant") || tag.contains("tw") || tag.contains("hk") ? "zh-Hant" : "zh-Hans")
        guard let path = Bundle.main.path(forResource: code, ofType: "lproj"),
              let bundle = Bundle(path: path) else { return key }
        return bundle.localizedString(forKey: key, value: key, table: nil)
    }
}

struct CourseWidgetRefreshFeedback: Decodable {
    enum Phase: String, Decodable { case working, synced, localOnly, failed }
    let phase: Phase
    let timestamp: TimeInterval

    static func load(from file: URL?, now: Date) -> Self? {
        guard let file else { return Self(phase: .failed, timestamp: now.timeIntervalSince1970) }
        guard let data = try? Data(contentsOf: file) else { return nil }
        return try? JSONDecoder().decode(Self.self, from: data)
    }

    func visible(at date: Date, snapshotAvailable: Bool) -> Phase? {
        let age = date.timeIntervalSince1970 - timestamp
        guard age >= 0, age < 300 else { return nil }
        if phase == .working && age >= 30 { return .failed }
        if !snapshotAvailable && (phase == .synced || phase == .localOnly) { return .failed }
        return phase
    }

    func transitions(after now: Date) -> [Date] {
        guard timestamp <= now.timeIntervalSince1970 else { return [] }
        let offsets: [TimeInterval] = phase == .working ? [30, 300] : [300]
        return offsets.map { Date(timeIntervalSince1970: timestamp + $0) }.filter { $0 > now }
    }
}

struct AgendaWidgetItem: Decodable, Identifiable {
    let id: Int64
    let title: String
    let dueDate: String
    let endDate: String
    let startTime: String?
    let endTime: String?
    let completed: Bool
    let completedAt: String?

    let createdAt: String?
    let location: String?

    init(id: Int64, title: String, dueDate: String, endDate: String, startTime: String?,
         endTime: String?, completed: Bool, completedAt: String?, location: String? = nil, createdAt: String? = nil) {
        self.id = id
        self.title = title
        self.dueDate = dueDate
        self.endDate = endDate
        self.startTime = startTime
        self.endTime = endTime
        self.completed = completed
        self.completedAt = completedAt
        self.createdAt = createdAt
        self.location = location
    }

    static let hideTargetSize: Double = 48

    struct Detail: Identifiable {
        let icon: String
        let text: String
        var id: String { icon }
    }

    // Derive layout and rendering from the same fields. A title-only task needs no trailing column.
    func details(condensed: Bool = false) -> [Detail] {
        var lines: [Detail] = []
        if dueDate != endDate, let first = WidgetDate.shortMonthDay(dueDate),
           let last = WidgetDate.shortMonthDay(endDate) {
            lines.append(Detail(icon: "calendar", text: "\(first) - \(last)"))
        }
        if let start = startTime, !start.isEmpty {
            let time = endTime.flatMap { $0.isEmpty ? nil : String($0.prefix(5)) }
                .map { "\(start.prefix(5)) - \($0)" } ?? String(start.prefix(5))
            lines.append(Detail(icon: "clock", text: time))
        }
        if let place = location?.trimmingCharacters(in: .whitespacesAndNewlines), !place.isEmpty {
            lines.append(Detail(icon: "location", text: place))
        }
        // When only a single detail fits, keep the time instead of dropping every detail.
        if condensed, let first = lines.first(where: { $0.icon == "clock" }) ?? lines.first {
            return [first]
        }
        return lines
    }

    struct Row: Identifiable {
        var id: Int64 { item.id }
        let item: AgendaWidgetItem
        let details: [Detail]
        let columnWidth: Double
        let titleLimit: Int
        let locationLimit: Int
        let height: Double
    }

    // As in Android's widgetMetadataWidth, leave at least 56 points for the title.
    // Width is the link's actual space after subtracting the completion and hide controls.
    func row(large: Bool, small: Bool, width: Double, condensed: Bool = false) -> Row {
        let lines = details(condensed: condensed)
        let available = max(0, width - 56 - 8)
        let stacked = small || available < 64
        let column = lines.isEmpty || stacked ? 0 : min(large ? 148 : 112, available)
        let titleWidth = max(0, width - (column > 0 ? column + 8 : 0))
        let titleLimit = condensed ? 1 : (stacked ? 2 : 4)
        let locationLimit = condensed || stacked ? 1 : 3
        let titleRows = Self.estimatedLines(title, width: titleWidth, size: large ? 16 : 14, limit: titleLimit)
        let detailRows = lines.reduce(0) { count, line in
            guard line.icon == "location" else { return count + 1 }
            return count + Self.estimatedLines(line.text, width: column - (large ? 20 : 18),
                                               size: large ? 13 : 11, limit: locationLimit)
        }
        let base: Double = large ? 46 : 34
        let titleHeight = Double(titleRows) * (large ? 20 : 18)
        let contentHeight = stacked
            ? (condensed ? titleHeight + 4 : max(base, titleHeight)) + Double(detailRows) * 15
            : max(titleHeight, Double(detailRows) * (large ? 16 : 14) + Double(max(0, detailRows - 1)) * 2 + 4)
        let height = max(base, contentHeight, completionToken == nil ? 0 : Self.hideTargetSize)
        return Row(item: self, details: lines, columnWidth: column, titleLimit: titleLimit,
                   locationLimit: locationLimit, height: height)
    }

    // Same width estimates as TodayTodoWidget.kt, respecting explicit line breaks as well.
    private static func estimatedLines(_ text: String, width: Double, size: Double, limit: Int) -> Int {
        guard limit > 1 else { return 1 }
        let capacity = max(1, width / size)
        var used = 0.0
        var rows = 1
        for character in text {
            let units = character.isWhitespace ? 0.35 : (character.isASCII ? 0.58 : 1.0)
            if character.isNewline || used + units > capacity {
                rows += 1
                if rows >= limit { break }
                used = 0
            }
            if !character.isNewline { used += units }
        }
        return rows
    }

    var completionToken: String? {
        guard completed, let completedAt, !completedAt.isEmpty else { return nil }
        return "\(id):\(completedAt)"
    }
}

enum AgendaWidgetHiddenCompletions {
    private static let key = "agendaWidgetHiddenCompletions"
    private static let retention: TimeInterval = 24 * 60 * 60

    private static func recent(_ defaults: UserDefaults, now: Date) -> [String: Double] {
        let entries = defaults.dictionary(forKey: key) as? [String: Double] ?? [:]
        return entries.filter { $0.value >= now.timeIntervalSince1970 - retention }
    }

    static func tokens(in defaults: UserDefaults, now: Date) -> Set<String> {
        Set(recent(defaults, now: now).keys)
    }

    static func hide(_ token: String, in defaults: UserDefaults, now: Date) {
        var entries = recent(defaults, now: now)
        entries[token] = now.timeIntervalSince1970
        defaults.set(entries, forKey: key)
    }
}

struct AgendaWidgetPayload: Decodable {
    let items: [AgendaWidgetItem]
    let showOverdue: Bool
    let overdueLimit: Int

    static func read(from file: URL?) -> Self? {
        guard let file, let data = try? Data(contentsOf: file) else { return nil }
        return try? decode(data)
    }

    static func decode(_ data: Data) throws -> Self {
        let decoder = JSONDecoder()
        if let payload = try? decoder.decode(Self.self, from: data) { return payload }
        return Self(items: try decoder.decode([AgendaWidgetItem].self, from: data), showOverdue: false, overdueLimit: 2)
    }
}

struct AgendaWidgetSection: Identifiable {
    let id: String
    let title: String
    let items: [AgendaWidgetItem]
    let totalCount: Int

    var isOverdue: Bool { id.isEmpty }

    static func make(items: [AgendaWidgetItem], at date: Date, calendar: Calendar,
                     showOverdue: Bool = false, overdueLimit: Int = 2,
                     hiddenCompletionTokens: Set<String> = []) -> [Self] {
        let today = WidgetDate.dayKey(date, calendar: calendar)
        let clock = WidgetDate.secondsSinceMidnight(date, calendar: calendar)
        let tomorrow = calendar.date(byAdding: .day, value: 1, to: date).map {
            WidgetDate.dayKey($0, calendar: calendar)
        }
        let dayAfterTomorrow = calendar.date(byAdding: .day, value: 2, to: date).map {
            WidgetDate.dayKey($0, calendar: calendar)
        }
        var groups: [String: [AgendaWidgetItem]] = [:]
        for item in items {
            if item.completed {
                if let token = item.completionToken, hiddenCompletionTokens.contains(token) { continue }
                guard let completion = completionTime(item, calendar: calendar),
                      (0..<180).contains(date.timeIntervalSince(completion)) else { continue }
            }
            let deadline = (item.endTime ?? item.startTime).flatMap(WidgetDate.secondsSinceMidnight)
            let isOverdue = item.endDate < today || (item.endDate == today && deadline.map { $0 <= clock } == true)
            if isOverdue && !showOverdue { continue }
            let key = isOverdue ? "" : max(item.dueDate, today)
            groups[key, default: []].append(item)
        }
        return groups.keys.sorted().map { key in
            let title: String
            let short = WidgetDate.shortMonthDay(key) ?? key
            if key.isEmpty { title = WidgetLanguage.text("已过期") }
            else if key == today { title = WidgetLanguage.text("今天") + " " + short }
            else if key == tomorrow { title = WidgetLanguage.text("明天") + " " + short }
            else if key == dayAfterTomorrow { title = WidgetLanguage.text("后天") + " " + short }
            else { title = short }
            let rows = groups[key, default: []]
            let sorted: [AgendaWidgetItem]
            if key.isEmpty {
                // Parse a deadline once per item, not twice for each sort comparison.
                let ranked = rows.map { item -> (item: AgendaWidgetItem, deadline: Date) in
                    let date = WidgetDate.parseDay(item.endDate, calendar: calendar) ?? .distantPast
                    if let time = item.endTime ?? item.startTime {
                        return (item, WidgetDate.courseTime(on: date, time: time, calendar: calendar,
                                                           repeatedTimePolicy: .first) ?? date)
                    }
                    let end = calendar.date(byAdding: .day, value: 1, to: date) ?? date
                    return (item, item.endDate < today ? end : date)
                }
                sorted = ranked.sorted { a, b in
                    if a.deadline != b.deadline { return a.deadline > b.deadline }
                    if a.item.createdAt != b.item.createdAt {
                        return (a.item.createdAt ?? "") > (b.item.createdAt ?? "")
                    }
                    return a.item.id > b.item.id
                }.map { $0.item }
            } else {
                sorted = rows.sorted { a, b in
                    if a.startTime != b.startTime { return (a.startTime ?? "") < (b.startTime ?? "") }
                    if a.createdAt != b.createdAt { return (a.createdAt ?? "") < (b.createdAt ?? "") }
                    return a.id < b.id
                }
            }
            return Self(
                id: key,
                title: title,
                items: key.isEmpty ? Array(sorted.prefix(max(1, min(8, overdueLimit)))) : sorted,
                totalCount: sorted.filter { !$0.completed }.count
            )
        }
    }

    // A large widget fits fewer than 16 rows. Keep the leading rows plus exact
    // header counts, and regenerate the full grouping only on the day boundary.
    static func timeline(after now: Date, payload: AgendaWidgetPayload, calendar: Calendar,
                         hiddenCompletionTokens: Set<String> = []) -> [(date: Date, sections: [Self])] {
        let today = WidgetDate.dayKey(now, calendar: calendar)
        let clock = WidgetDate.secondsSinceMidnight(now, calendar: calendar)
        var constant: [AgendaWidgetItem] = []
        var changing: [AgendaWidgetItem] = []
        for item in payload.items {
            if item.completed {
                if let token = item.completionToken, hiddenCompletionTokens.contains(token) { continue }
                guard let completion = completionTime(item, calendar: calendar),
                      now.timeIntervalSince(completion) < 180 else { continue }
                changing.append(item)
            } else if item.endDate == today, let time = item.endTime ?? item.startTime,
                      let deadline = WidgetDate.secondsSinceMidnight(time), deadline > clock {
                changing.append(item)
            } else {
                constant.append(item)
            }
        }
        func group(_ items: [AgendaWidgetItem], _ date: Date) -> [Self] {
            make(items: items, at: date, calendar: calendar, showOverdue: payload.showOverdue,
                 overdueLimit: payload.overdueLimit)
        }
        let capacity = 16
        let fixed = group(constant, now)
        var candidates = changing
        var extras: [String: Int] = [:]
        for section in fixed.prefix(capacity) {
            let rows = section.items.prefix(capacity)
            candidates.append(contentsOf: rows)
            extras[section.id] = section.totalCount - rows.count
        }
        // Refill this rolling window at its final entry. Do not enqueue an
        // unbounded number of large payloads for a day with many time changes.
        let dates = timelineDates(after: now, items: changing, calendar: calendar).prefix(32)
        return dates.map { date in
            let sameDay = calendar.isDate(date, inSameDayAs: now)
            let groups = sameDay ? group(candidates, date) : group(constant + changing, date)
            let sections = groups.prefix(capacity).map { section in
                let extra = sameDay ? (extras[section.id] ?? 0) : 0
                return Self(id: section.id, title: section.title, items: Array(section.items.prefix(capacity)),
                            totalCount: section.totalCount + extra)
            }
            return (date: date, sections: sections)
        }
    }

    static func timelineDates(after now: Date, items: [AgendaWidgetItem], calendar: Calendar) -> [Date] {
        let today = calendar.startOfDay(for: now)
        guard let midnight = calendar.date(byAdding: .day, value: 1, to: today) else { return [now] }
        let dayKey = WidgetDate.dayKey(today, calendar: calendar)
        let timeChanges = items.compactMap { item -> Date? in
            if item.completed {
                return completionTime(item, calendar: calendar)?.addingTimeInterval(180)
            }
            guard item.endDate == dayKey,
                  let time = item.endTime ?? item.startTime else { return nil }
            return WidgetDate.courseTime(on: today, time: time, calendar: calendar, repeatedTimePolicy: .first)
        }
        let transitions = Set(timeChanges.filter { $0 > now && $0 < midnight })
        return [now] + transitions.sorted() + [midnight]
    }

    private static func completionTime(_ item: AgendaWidgetItem, calendar: Calendar) -> Date? {
        guard let timestamp = item.completedAt, timestamp.count >= 16,
              let day = WidgetDate.parseDay(String(timestamp.prefix(10)), calendar: calendar) else { return nil }
        return WidgetDate.courseTime(on: day, time: String(timestamp.dropFirst(11).prefix(8)),
                                     calendar: calendar, repeatedTimePolicy: .first)
    }
}

struct CourseSnapshot: Codable, Equatable, Identifiable {
    let id: String
    let name: String
    let formattedName: String?
    let widgetShortName: String?
    let teacher: String
    let position: String
    let startTime: String
    let endTime: String
    let isSkipped: Bool
    let date: String
    let colorIndex: Int

    var fullDisplayName: String {
        if let value = formattedName, !value.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            return value
        }
        return name.replacingOccurrences(of: "（", with: "(").replacingOccurrences(of: "）", with: ")")
    }

    var narrowDisplayName: String {
        let shortName = widgetShortName?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        return shortName.isEmpty ? fullDisplayName : shortName
    }

    var locationText: String { position.trimmingCharacters(in: .whitespacesAndNewlines) }
    var teacherText: String { teacher.trimmingCharacters(in: .whitespacesAndNewlines) }

    // The two narrow Android layouts put the first available value beside the time.
    var narrowInfo: String { locationText.isEmpty ? teacherText : locationText }
    var narrowTeacher: String { locationText.isEmpty ? "" : teacherText }

    var startLabel: String { String(startTime.prefix(5)).trimmingCharacters(in: .whitespacesAndNewlines) }
    var endLabel: String { String(endTime.prefix(5)).trimmingCharacters(in: .whitespacesAndNewlines) }
    var timeRange: String { [startLabel, endLabel].filter { !$0.isEmpty }.joined(separator: "–") }
}

// The course list has a time column and up to three lines of course information.
// Match the Android 60-point rows when possible, shrinking only to fit whole rows.
struct CourseListMetrics {
    static let dividerHeight: Double = 1
    let visibleCount: Int
    let rowHeight: Double

    init(height: Double, count: Int) {
        let available = max(0, height)
        let capacity = Int((available + Self.dividerHeight) / (44 + Self.dividerHeight))
        visibleCount = min(max(count, 0), capacity)
        let dividers = Double(max(0, visibleCount - 1)) * Self.dividerHeight
        rowHeight = visibleCount == 0 ? 0 : min(60, (available - dividers) / Double(visibleCount))
    }
}

struct CourseColorSnapshot: Codable, Equatable {
    let lightArgb: String
    let darkArgb: String
}

struct ScheduleSnapshot: Codable, Equatable {
    let semesterStartDate: String?
    let semesterTotalWeeks: Int
    let firstDayOfWeek: Int
    var dataThroughDate: String
    let courses: [CourseSnapshot]
    let colors: [CourseColorSnapshot]

    static let filename = "schedule-widget.json"

    static func load(from url: URL) throws -> ScheduleSnapshot {
        var snapshot = try JSONDecoder().decode(Self.self, from: Data(contentsOf: url))
        // Older app versions wrote a 35-day expiry for a seven-day file.
        let calendar = WidgetDate.calendar()
        if let modified = try url.resourceValues(forKeys: [.contentModificationDateKey]).contentModificationDate,
           let end = calendar.date(byAdding: .day, value: 6, to: modified) {
            snapshot.dataThroughDate = min(snapshot.dataThroughDate, WidgetDate.dayKey(end, calendar: calendar))
        }
        return snapshot
    }

    func week(on date: Date, calendar: Calendar) -> Int? {
        guard semesterTotalWeeks > 0, (1...7).contains(firstDayOfWeek),
              let semesterStartDate, let start = WidgetDate.parseDay(semesterStartDate, calendar: calendar),
              let weekStart = startOfWeek(containing: start, calendar: calendar),
              let displayedWeek = startOfWeek(containing: date, calendar: calendar),
              let days = calendar.dateComponents([.day], from: weekStart, to: displayedWeek).day,
              days >= 0 else { return nil }

        let weekNumber = days / 7 + 1
        return weekNumber <= semesterTotalWeeks ? weekNumber : nil
    }

    func day(at date: Date, calendar: Calendar) -> ScheduleDay {
        guard let semesterStartDate,
              WidgetDate.parseDay(semesterStartDate, calendar: calendar) != nil,
              semesterTotalWeeks > 0,
              (1...7).contains(firstDayOfWeek) else { return .unconfigured }

        let key = WidgetDate.dayKey(date, calendar: calendar)
        guard WidgetDate.parseDay(dataThroughDate, calendar: calendar) != nil,
              key <= dataThroughDate else { return .expired }
        guard let week = week(on: date, calendar: calendar) else { return .vacation }

        let all = courses.filter { !$0.isSkipped && $0.date == key }.sorted {
            let lhs = WidgetDate.secondsSinceMidnight($0.startTime) ?? Int.max
            let rhs = WidgetDate.secondsSinceMidnight($1.startTime) ?? Int.max
            return lhs == rhs ? $0.id < $1.id : lhs < rhs
        }
        let localTime = WidgetDate.secondsSinceMidnight(date, calendar: calendar)
        let remaining = all.filter { course in
            guard let end = WidgetDate.secondsSinceMidnight(course.endTime) else { return true }
            return end > localTime
        }
        return .schoolDay(week: week, all: all, remaining: remaining)
    }

    func argb(for course: CourseSnapshot, dark: Bool) -> UInt32? {
        guard colors.indices.contains(course.colorIndex) else { return nil }
        let shades = colors[course.colorIndex]
        let value = dark ? shades.darkArgb : shades.lightArgb
        guard value.utf8.count == 8 else { return nil }
        return UInt32(value, radix: 16)
    }

    func timelineDates(after now: Date, calendar: Calendar) -> [Date] {
        let today = calendar.startOfDay(for: now)
        guard let tomorrow = calendar.date(byAdding: .day, value: 1, to: today),
              let followingDay = calendar.date(byAdding: .day, value: 2, to: today) else { return [now] }

        let days = [today, tomorrow]
        var transitions: Set<Date> = [now, tomorrow, followingDay]
        for day in days {
            let key = WidgetDate.dayKey(day, calendar: calendar)
            for course in courses where !course.isSkipped && course.date == key {
                for time in [course.startTime, course.endTime] {
                    for policy in [Calendar.RepeatedTimePolicy.first, .last] {
                        if let instant = WidgetDate.courseTime(on: day, time: time, calendar: calendar, repeatedTimePolicy: policy),
                           instant > now, instant < followingDay {
                            transitions.insert(instant)
                        }
                    }
                }
            }
        }
        if let daylightSavingChange = calendar.timeZone.nextDaylightSavingTimeTransition(after: now),
           daylightSavingChange < followingDay {
            transitions.insert(daylightSavingChange)
        }
        // Keep date rollovers separate. Coalesce closely spaced course changes
        // to fit WidgetKit's roughly five-minute timeline spacing.
        let boundaries: Set<Date> = [now, tomorrow, followingDay]
        var timeline: [Date] = []
        for date in transitions.sorted() {
            if let last = timeline.last, !boundaries.contains(last), !boundaries.contains(date),
               date.timeIntervalSince(last) < 5 * 60 {
                timeline[timeline.count - 1] = date
            } else {
                timeline.append(date)
            }
        }
        return timeline
    }

    private func startOfWeek(containing date: Date, calendar: Calendar) -> Date? {
        let weekdaysFromSunday = calendar.component(.weekday, from: date) - 1
        let weekdaysFromFirst = (weekdaysFromSunday - firstDayOfWeek + 7) % 7
        return calendar.date(byAdding: .day, value: -weekdaysFromFirst, to: calendar.startOfDay(for: date))
    }
}

enum ScheduleDay: Equatable {
    case unconfigured
    case expired
    case vacation
    case schoolDay(week: Int, all: [CourseSnapshot], remaining: [CourseSnapshot])

    var week: Int? {
        guard case .schoolDay(let week, _, _) = self else { return nil }
        return week
    }

    var all: [CourseSnapshot] {
        guard case .schoolDay(_, let all, _) = self else { return [] }
        return all
    }

    var remaining: [CourseSnapshot] {
        guard case .schoolDay(_, _, let remaining) = self else { return [] }
        return remaining
    }

    var hasClasses: Bool { !all.isEmpty }
}

enum WidgetDate {
    static func calendar(timeZone: TimeZone = .current) -> Calendar {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = timeZone
        return calendar
    }

    static func dayKey(_ date: Date, calendar: Calendar) -> String {
        let parts = calendar.dateComponents([.year, .month, .day], from: date)
        return String(format: "%04d-%02d-%02d", parts.year ?? 0, parts.month ?? 0, parts.day ?? 0)
    }

    static func shortMonthDay(_ key: String) -> String? {
        let parts = key.split(separator: "-")
        guard parts.count == 3, let month = Int(parts[1]), let day = Int(parts[2]) else { return nil }
        return "\(month)/\(day)"
    }

    static func courseWidgetLabel(_ date: Date, calendar: Calendar) -> String {
        let parts = calendar.dateComponents([.month, .day, .weekday], from: date)
        let formatter = DateFormatter()
        formatter.locale = WidgetLanguage.locale
        formatter.timeZone = calendar.timeZone
        formatter.dateFormat = "EEE"
        let weekday = formatter.string(from: date)
        return String(format: "%d.%02d", parts.month ?? 0, parts.day ?? 0) + " " + weekday
    }

    static func parseDay(_ string: String, calendar: Calendar) -> Date? {
        let parts = string.split(separator: "-", omittingEmptySubsequences: false)
        guard parts.count == 3, parts[0].count == 4, parts[1].count == 2, parts[2].count == 2,
              let year = Int(parts[0]), let month = Int(parts[1]), let day = Int(parts[2]),
              let date = calendar.date(from: DateComponents(year: year, month: month, day: day)),
              dayKey(date, calendar: calendar) == string else { return nil }
        return date
    }

    static func secondsSinceMidnight(_ time: String) -> Int? {
        let parts = time.split(separator: ":", omittingEmptySubsequences: false)
        guard (2...3).contains(parts.count),
              let hour = Int(parts[0]), (0..<24).contains(hour),
              let minute = Int(parts[1]), (0..<60).contains(minute) else { return nil }
        let second = parts.count == 3 ? Int(parts[2]) : 0
        guard let second, (0..<60).contains(second) else { return nil }
        return hour * 3600 + minute * 60 + second
    }

    static func secondsSinceMidnight(_ date: Date, calendar: Calendar) -> Int {
        let parts = calendar.dateComponents([.hour, .minute, .second], from: date)
        return (parts.hour ?? 0) * 3600 + (parts.minute ?? 0) * 60 + (parts.second ?? 0)
    }

    static func courseTime(
        on day: Date, time: String, calendar: Calendar, repeatedTimePolicy: Calendar.RepeatedTimePolicy
    ) -> Date? {
        guard let seconds = secondsSinceMidnight(time) else { return nil }
        let startOfDay = calendar.startOfDay(for: day)
        let timeOfDay = DateComponents(hour: seconds / 3600, minute: (seconds / 60) % 60, second: seconds % 60)
        guard let date = calendar.nextDate(
            after: startOfDay.addingTimeInterval(-1),
            matching: timeOfDay,
            matchingPolicy: .strict,
            repeatedTimePolicy: repeatedTimePolicy,
            direction: .forward
        ), calendar.isDate(date, inSameDayAs: startOfDay) else { return nil }
        return date
    }

    static func isInProgress(_ course: CourseSnapshot, at date: Date, calendar: Calendar) -> Bool {
        guard course.date == dayKey(date, calendar: calendar),
              let start = secondsSinceMidnight(course.startTime),
              let end = secondsSinceMidnight(course.endTime) else { return false }

        let time = secondsSinceMidnight(date, calendar: calendar)
        return start <= time && time < end
    }
}
