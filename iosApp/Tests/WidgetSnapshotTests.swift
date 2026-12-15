import Foundation

@main
struct WidgetSnapshotTests {
    static func main() throws {
        let utc = WidgetDate.calendar(timeZone: TimeZone(secondsFromGMT: 0)!)
        let tokyo = WidgetDate.calendar(timeZone: TimeZone(identifier: "Asia/Tokyo")!)
        let newYork = WidgetDate.calendar(timeZone: TimeZone(identifier: "America/New_York")!)
        let snapshot = try loadFixture()

        try testNamesAndWireFormat(snapshot)
        testPalette(snapshot)
        testDaySelection(snapshot, calendar: utc)
        testWeekAndTimeZone(snapshot, utc: utc, tokyo: tokyo, newYork: newYork)
        testTransitions(snapshot, calendar: utc)
        testShortClassesKeepTheirOwnTransitions(snapshot, calendar: utc)
        try testSnapshotRefresh(snapshot)
        try testAgendaWidget(calendar: utc)
        try testCourseWidgetRefresh()
        try testAgendaTimeline(calendar: utc)
        print("10 WidgetSnapshot test groups passed")
    }

    static func testCourseWidgetRefresh() throws {
        let now = date("2026-11-30T09:00:00Z")
        let file = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: file) }
        typealias Feedback = CourseWidgetRefreshFeedback
        expect(Feedback.load(from: file, now: now) == nil, "No result before the first refresh")
        expect(Feedback.load(from: nil, now: now)?.phase == .failed, "Missing App Group cannot be success")
        for phase: Feedback.Phase in [.working, .synced, .localOnly, .failed] {
            let data = try JSONSerialization.data(withJSONObject: [
                "phase": phase.rawValue, "timestamp": now.timeIntervalSince1970
            ])
            try data.write(to: file, options: .atomic)
            let result = Feedback.load(from: file, now: now)!
            expect(result.visible(at: now, snapshotAvailable: true) == phase, "Receipt round trip")
            expect(result.visible(at: now.addingTimeInterval(-1), snapshotAvailable: true) == nil, "Future result is ignored")
            expect(result.visible(at: now.addingTimeInterval(300), snapshotAvailable: true) == nil, "Old badges expire")
            expect(result.visible(at: now, snapshotAvailable: false) == (phase == .working ? .working : .failed),
                   "Unreadable snapshots cannot be marked synced")
            let end = now.addingTimeInterval(300)
            if phase == .working {
                let timeout = now.addingTimeInterval(30)
                expect(result.visible(at: timeout, snapshotAvailable: true) == .failed, "Interrupted refresh cannot spin forever")
                expect(result.transitions(after: now) == [timeout, end], "Timeline covers interruption and expiry")
            } else {
                expect(result.transitions(after: now) == [end], "Terminal state has one cleanup entry")
            }
        }
        try Data("corrupt".utf8).write(to: file)
        expect(Feedback.load(from: file, now: now) == nil, "Malformed receipt cannot become success")
    }

    static func testAgendaWidget(calendar: Calendar) throws {
        let json = """
        {"showOverdue":true,"overdueLimit":1,"items":[
          {"id":1,"title":"Yesterday","dueDate":"2026-11-29","endDate":"2026-11-29","completed":false},
          {"id":2,"title":"Due earlier","dueDate":"2026-11-30","endDate":"2026-11-30","endTime":"08:30","completed":false},
          {"id":3,"title":"Spanning","dueDate":"2026-11-29","endDate":"2026-12-02","completed":false},
          {"id":4,"title":"Tomorrow","dueDate":"2026-12-01","endDate":"2026-12-01","completed":false},
          {"id":5,"title":"Recently done","dueDate":"2026-11-30","endDate":"2026-11-30","completed":true,"completedAt":"2026-11-30T08:58","location":"Library"},
          {"id":6,"title":"Earlier completion","dueDate":"2026-11-30","endDate":"2026-11-30","completed":true,"completedAt":"2026-11-30T08:00"}
        ]}
        """
        let payload = try AgendaWidgetPayload.decode(Data(json.utf8))
        let now = date("2026-11-30T09:00:00Z")
        let sections = AgendaWidgetSection.make(items: payload.items, at: now, calendar: calendar,
                                                showOverdue: payload.showOverdue, overdueLimit: payload.overdueLimit)
        expect(sections.map(\.id) == ["", "2026-11-30", "2026-12-01"], "Agenda sections cover overdue, today and upcoming")
        expect(sections.map(\.title) == ["已过期", "今天 11/30", "明天 12/1"], "Agenda headers use Android's date labels")
        expect(sections.map(\.totalCount) == [2, 1, 1], "Section totals exclude completed and include hidden overdue rows")
        let weekday = DateFormatter()
        weekday.locale = WidgetLanguage.locale
        weekday.timeZone = calendar.timeZone
        weekday.dateFormat = "EEE"
        expect(WidgetDate.courseWidgetLabel(now, calendar: calendar) == "11.30 " + weekday.string(from: now),
               "Course headers use the selected language and the widget time zone")
        expect(sections.map { $0.items.map(\.id) } == [[2], [3, 5], [4]], "Agenda rows honor completion and overdue limits")
        let timed = AgendaWidgetItem(id: 7, title: "Due later", dueDate: "2026-11-30", endDate: "2026-11-30",
                                     startTime: "09:30", endTime: "10:00", completed: false, completedAt: nil)
        let detailed = AgendaWidgetItem(id: 8, title: "Detailed", dueDate: "2026-11-29", endDate: "2026-12-02",
                                      startTime: "09:30", endTime: "10:00", completed: false, completedAt: nil, location: "Library")
        expect(payload.items[0].details().isEmpty, "Title-only rows leave the entire detail area to the title")
        expect(timed.details().map(\.text) == ["09:30 - 10:00"], "Small and wide widgets both show time")
        expect(detailed.details().map(\.text) == ["11/29 - 12/2", "09:30 - 10:00", "Library"],
               "Show date, time and location in Android order")
        expect(detailed.details(condensed: true).map(\.text) == ["09:30 - 10:00"],
               "A tight last row still shows the time")
        expect(detailed.row(large: false, small: true, width: 90).height == 79,
               "Small row fits title plus all three details")
        let completedRow = payload.items[4].row(large: false, small: false, width: 172)
        expect(completedRow.height == 48 && payload.items[4].row(large: false, small: false, width: 172,
                                                                 condensed: true).height == 48,
               "Neither normal nor tight completed rows can clip the 48-point hide target")
        expect(completedRow.columnWidth == 108, "The trailing column yields to the title and hide target")
        expect(detailed.row(large: false, small: false, width: 230).height == 50, "Medium row fits three metadata lines")
        expect(detailed.row(large: true, small: false, width: 264).height == 56, "Large row fits larger metadata")
        let plain = payload.items[0].row(large: false, small: false, width: 230)
        expect(plain.height == 34 && plain.columnWidth == 0, "Title-only rows do not reserve an empty column")
        let long = AgendaWidgetItem(id: 9, title: "完成设计与建造课程实验的检验记录和总结报告，交上去之前检查格式", dueDate: "2026-11-30",
                                    endDate: "2026-11-30", startTime: "09:00", endTime: "11:00", completed: false,
                                    completedAt: nil, location: "北洋园校区第四十八教学楼三楼设计与建造开放实验室")
        let wide = long.row(large: false, small: false, width: 230)
        expect(wide.columnWidth == 112 && wide.height == 72 && wide.titleLimit == 4 && wide.locationLimit == 3,
               "Long titles and locations can wrap instead of colliding with the next row")
        let tight = long.row(large: false, small: false, width: 230, condensed: true)
        expect(tight.height == 34 && tight.details.map(\.text) == ["09:00 - 11:00"] && tight.titleLimit == 1,
               "A short final slot still carries the time")
        let narrow = long.row(large: false, small: true, width: 74)
        expect(narrow.columnWidth == 0 && narrow.height == 66, "Small rows stack metadata below the title")
        let transitions = AgendaWidgetSection.timelineDates(after: now, items: payload.items + [timed], calendar: calendar)
        expect(transitions == [now, date("2026-11-30T09:01:00Z"), date("2026-11-30T10:00:00Z"),
                               date("2026-12-01T00:00:00Z")], "Agenda refreshes at completion expiry, deadline and midnight")
        let hidden = AgendaWidgetSection.make(items: payload.items, at: now, calendar: calendar)
        expect(hidden.flatMap(\.items).map(\.id) == [3, 5, 4], "Overdue items are hidden by default")
        let suite = "WidgetSnapshotTests." + UUID().uuidString
        let defaults = UserDefaults(suiteName: suite)!
        defer { defaults.removePersistentDomain(forName: suite) }
        let completed = payload.items[4]
        expect(completed.location == "Library", "Agenda reads location from the shared snapshot")
        expect(payload.items[0].location == nil, "Older snapshots without location remain readable")
        let beforeExpiry = AgendaWidgetSection.make(items: [completed], at: date("2026-11-30T09:00:59Z"), calendar: calendar)
        let afterExpiry = AgendaWidgetSection.make(items: [completed], at: date("2026-11-30T09:01:00Z"), calendar: calendar)
        expect(beforeExpiry.flatMap(\.items).map(\.id) == [5] && afterExpiry.isEmpty, "Undo rows expire at three minutes")
        let token = completed.completionToken!
        AgendaWidgetHiddenCompletions.hide(token, in: defaults, now: now)
        let hiddenTokens = AgendaWidgetHiddenCompletions.tokens(in: defaults, now: now)
        let filtered = AgendaWidgetSection.make(items: payload.items, at: now, calendar: calendar,
                                                hiddenCompletionTokens: hiddenTokens)
        expect(filtered.flatMap(\.items).map(\.id) == [3, 4], "Only the hidden completion disappears")
        expect(payload.items[4].completed, "Widget hiding must not change the todo snapshot")
        let sameTaskCompletedAgain = AgendaWidgetItem(id: completed.id, title: completed.title,
            dueDate: completed.dueDate, endDate: completed.endDate, startTime: nil, endTime: nil,
            completed: true, completedAt: "2026-11-30T08:59")
        let visibleAgain = AgendaWidgetSection.make(items: [sameTaskCompletedAgain], at: now,
                                                   calendar: calendar, hiddenCompletionTokens: hiddenTokens)
        expect(visibleAgain.flatMap(\.items).map(\.id) == [5], "A later completion is a different token")
        expect(AgendaWidgetHiddenCompletions.tokens(in: defaults, now: now.addingTimeInterval(86_401)).isEmpty,
               "Old hide markers expire")
        let legacy = try AgendaWidgetPayload.decode(Data("""
        [{"id":8,"title":"Prior snapshot","dueDate":"2026-11-30","endDate":"2026-11-30","completed":false}]
        """.utf8))
        expect(legacy.items.first?.id == 8 && !legacy.showOverdue, "Existing installed snapshots remain readable")
    }

    static func testAgendaTimeline(calendar: Calendar) throws {
        let file = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: file) }
        expect(AgendaWidgetPayload.read(from: nil) == nil, "Missing App Group must show unavailable")
        expect(AgendaWidgetPayload.read(from: file) == nil, "A failed snapshot read is not an empty list")
        try Data("not json".utf8).write(to: file)
        expect(AgendaWidgetPayload.read(from: file) == nil, "A corrupt snapshot must not show no tasks")
        try Data("[]".utf8).write(to: file)
        expect(AgendaWidgetPayload.read(from: file)?.items.isEmpty == true, "Valid empty snapshots stay empty")

        let now = date("2026-11-30T09:00:00Z")
        var items: [AgendaWidgetItem] = []
        for index in 0..<2000 {
            let day = index % 2 == 0 ? "2026-11-29" : "2026-12-01"
            items.append(AgendaWidgetItem(id: Int64(index), title: "Static", dueDate: day, endDate: day,
                                          startTime: nil, endTime: nil, completed: false, completedAt: nil))
        }
        items.append(AgendaWidgetItem(id: 2000, title: "Due", dueDate: "2026-11-30", endDate: "2026-11-30",
                                      startTime: "09:15", endTime: "09:30", completed: false, completedAt: nil))
        items.append(AgendaWidgetItem(id: 2001, title: "Undo", dueDate: "2026-11-29", endDate: "2026-11-29",
                                      startTime: nil, endTime: nil, completed: true,
                                      completedAt: "2026-11-30T08:59", createdAt: "2026-11-29T08:59"))
        let payload = AgendaWidgetPayload(items: items, showOverdue: true, overdueLimit: 3)
        let entries = AgendaWidgetSection.timeline(after: now, payload: payload, calendar: calendar)
        expect(entries.count == 4, "Emit now, expiry, deadline and midnight")
        for entry in entries {
            let expected = AgendaWidgetSection.make(items: items, at: entry.date, calendar: calendar,
                                                    showOverdue: true, overdueLimit: 3)
            expect(entry.sections.map(\.id) == expected.map(\.id), "Grouping matches a full snapshot")
            expect(entry.sections.map(\.totalCount) == expected.map(\.totalCount), "Preserve complete counts")
            for (visible, full) in zip(entry.sections, expected) {
                expect(visible.items.map(\.id) == full.items.prefix(16).map(\.id),
                       "Fill rows after expiry without changing order, even at midnight")
            }
        }
        var deadlines: [AgendaWidgetItem] = []
        for minute in 1...50 {
            let time = String(format: "10:%02d", minute)
            deadlines.append(AgendaWidgetItem(id: Int64(minute), title: "Due", dueDate: "2026-11-30",
                                               endDate: "2026-11-30", startTime: nil, endTime: time,
                                               completed: false, completedAt: nil))
        }
        let busy = AgendaWidgetPayload(items: deadlines, showOverdue: true, overdueLimit: 2)
        let window = AgendaWidgetSection.timeline(after: now, payload: busy, calendar: calendar)
        expect(window.count == 32, "Timeline memory is bounded")
        let next = AgendaWidgetSection.timeline(after: window.last!.date, payload: busy, calendar: calendar)
        expect(next[1].date == date("2026-11-30T10:32:00Z"), "Next rolling window resumes from the last entry")
    }

    static func testNamesAndWireFormat(_ snapshot: ScheduleSnapshot) throws {
        testCourseListMetrics(snapshot)
        let named = snapshot.courses[0]
        expect(named.name == "大学物理（上）", "Original database name must remain unchanged")
        expect(named.formattedName == "大学物理(上)", "Exporter supplies the formatted full name")
        expect(named.widgetShortName == " 物理课\n", "The optional abbreviation is retained exactly on disk")
        expect(named.narrowDisplayName == "物理课", "Narrow tiles prefer the trimmed abbreviation")
        expect(named.fullDisplayName == "大学物理(上)", "Wide tiles use the complete formatted name")
        expect(snapshot.courses[1].narrowDisplayName == "数字电路(实验)", "Missing abbreviation falls back")
        expect(snapshot.courses[2].narrowDisplayName == "大学英语(听说)", "Whitespace-only abbreviation falls back")
        expect(snapshot.courses[3].narrowDisplayName == "工程数学(上)", "Null abbreviation falls back")
        expect(snapshot.courses[2].timeRange == "12:30", "Absent end time leaves only the existing time")
        expect(snapshot.courses.prefix(4).map(\.narrowInfo) == ["A203", "B201", "李老师", ""],
               "Narrow course rows use teacher beside time when the location is absent, else inline time with title")
        expect(snapshot.courses.prefix(4).map(\.narrowTeacher) == ["张老师", "", "", ""],
               "Only show a separate teacher row when both fields are present")
        let data = try JSONEncoder().encode(snapshot)
        let decoded = try JSONDecoder().decode(ScheduleSnapshot.self, from: data)
        expect(decoded == snapshot, "JSON round trip preserves course and palette fields")
    }

    static func testCourseListMetrics(_ snapshot: ScheduleSnapshot) {
        expect(snapshot.courses[3].startLabel == "14:00" && snapshot.courses[3].endLabel == "15:00",
               "List times occupy separate lines with no seconds")
        expect(snapshot.courses[2].startLabel == "12:30" && snapshot.courses[2].endLabel.isEmpty,
               "Do not render a blank end-time placeholder")
        for (height, count, expected) in [(43, 1, 0), (89, 3, 2), (110, 4, 2), (121, 9, 2),
                                          (300, 7, 6), (300, 1, 1), (300, 0, 0)] {
            let metrics = CourseListMetrics(height: Double(height), count: count)
            expect(metrics.visibleCount == expected, "Only complete course rows are rendered")
            let used = Double(expected) * metrics.rowHeight + Double(max(0, expected - 1))
            expect(used <= Double(height) && metrics.rowHeight <= 60, "Course rows and dividers fit together")
            expect(expected == 0 || metrics.rowHeight >= 44, "Leave space for title, location and teacher")
        }
    }

    static func testPalette(_ snapshot: ScheduleSnapshot) {
        expect(snapshot.colors.count == 24, "All palette entries must be decoded")
        for index in 0..<24 {
            let course = CourseSnapshot(
                id: "palette-\(index)", name: "课程", formattedName: nil, widgetShortName: nil,
                teacher: "", position: "", startTime: "", endTime: "", isSkipped: false,
                date: "2026-10-30", colorIndex: index
            )
            expect(snapshot.argb(for: course, dark: false) == 0xFF000000 + UInt32(index), "Light color index \(index)")
            expect(snapshot.argb(for: course, dark: true) == 0xFF100000 + UInt32(index), "Dark color index \(index)")
        }
        expect(snapshot.argb(for: snapshot.courses[2], dark: false) == nil, "Unmapped index requests accent fallback")
        expect(snapshot.argb(for: snapshot.courses[4], dark: true) == nil, "Negative index requests accent fallback")
    }

    static func testDaySelection(_ snapshot: ScheduleSnapshot, calendar: Calendar) {
        let duringClass = date("2026-10-30T08:40:00Z")
        let friday = snapshot.day(at: duringClass, calendar: calendar)
        expect(friday.week == 1, "Friday is in the first aligned semester week")
        expect(friday.all.map(\.id) == ["physics", "digital", "english"], "Courses sort by time and omit skipped entries")
        expect(friday.remaining.first?.id == "physics", "The current course is first among remaining courses")
        expect(WidgetDate.isInProgress(snapshot.courses[0], at: duringClass, calendar: calendar), "Course is in progress")
        let afterClass = date("2026-10-30T09:15:00Z")
        expect(snapshot.day(at: afterClass, calendar: calendar).remaining.first?.id == "digital", "End boundary removes the course")
        expect(!WidgetDate.isInProgress(snapshot.courses[0], at: afterClass, calendar: calendar), "End boundary is exclusive")

        let fridayNoEnd = snapshot.day(at: date("2026-10-30T17:00:00Z"), calendar: calendar)
        expect(fridayNoEnd.remaining.map(\.id) == ["english"], "No end time preserves the course as on Android")

        let saturday = snapshot.day(at: date("2026-10-31T16:30:00Z"), calendar: calendar)
        expect(saturday.hasClasses && saturday.remaining.isEmpty, "Finished is distinct from a day without courses")
        expect(saturday.all.map(\.id) == ["math"], "Weekend classes are included")
        let sunday = snapshot.day(at: date("2026-11-01T12:00:00Z"), calendar: calendar)
        expect(sunday.remaining.first?.id == "project", "Sunday's remaining class is retained")
        expect(snapshot.day(at: date("2026-11-03T12:00:00Z"), calendar: calendar) == .expired, "Stale snapshot must not assert there are no classes")
    }

    static func testWeekAndTimeZone(
        _ snapshot: ScheduleSnapshot, utc: Calendar, tokyo: Calendar, newYork: Calendar
    ) {
        let moment = date("2026-11-01T16:10:00Z")
        expect(snapshot.week(on: moment, calendar: utc) == 1, "Sunday UTC remains in week 1")
        expect(snapshot.week(on: moment, calendar: tokyo) == 2, "The same instant in Tokyo is Monday of week 2")
        expect(WidgetDate.dayKey(moment, calendar: tokyo) == "2026-11-02", "Grouping is by local date")
        expect(snapshot.week(on: date("2026-11-02T05:15:00Z"), calendar: newYork) == 2, "Week calculation survives DST")
        expect(snapshot.day(at: date("2026-10-25T12:00:00Z"), calendar: utc) == .vacation, "Before term is vacation")
        expect(snapshot.day(at: date("2026-11-10T12:00:00Z"), calendar: utc) == .expired, "Expired snapshots prompt a refresh even beyond the cached term")
        let sundayStart = ScheduleSnapshot(
            semesterStartDate: snapshot.semesterStartDate, semesterTotalWeeks: snapshot.semesterTotalWeeks,
            firstDayOfWeek: 7, dataThroughDate: snapshot.dataThroughDate,
            courses: snapshot.courses, colors: snapshot.colors
        )
        expect(sundayStart.week(on: moment, calendar: utc) == 2, "Sunday-start term changes week on Sunday")
        let unconfigured = ScheduleSnapshot(
            semesterStartDate: nil, semesterTotalWeeks: 0, firstDayOfWeek: 1,
            dataThroughDate: snapshot.dataThroughDate, courses: [], colors: []
        )
        expect(unconfigured.day(at: moment, calendar: utc) == .unconfigured, "Missing term offers setup guidance")
        expect(WidgetDate.parseDay("2026-02-30", calendar: utc) == nil, "Impossible date is rejected")
    }

    static func testTransitions(_ snapshot: ScheduleSnapshot, calendar: Calendar) {
        let now = date("2026-10-30T08:40:00Z")
        let timeline = snapshot.timelineDates(after: now, calendar: calendar)
        expect(timeline.first == now, "The widget has a current entry")
        expect(Set(timeline).count == timeline.count, "Entries are unique")
        expect(timeline == timeline.sorted(), "Entries are monotonic")
        expect(timeline.contains(date("2026-10-30T09:15:00Z")), "Course end updates today's queue")
        expect(!timeline.contains(date("2026-10-30T13:45:00Z")), "Skipped classes do not schedule updates")
        expect(timeline.contains(date("2026-10-31T00:00:00Z")), "Local midnight starts the next day")
        expect(timeline.contains(date("2026-10-31T14:00:00Z")), "Timeline also covers the next day's start times")
        expect(timeline.contains(date("2026-11-01T00:00:00Z")), "Timeline survives deferred reload at the first boundary")
        let zone = WidgetDate.calendar(timeZone: TimeZone(identifier: "America/New_York")!)
        let dstTimeline = snapshot.timelineDates(after: date("2026-10-31T17:00:00Z"), calendar: zone)
        expect(dstTimeline.contains(date("2026-11-02T05:00:00Z")), "After the clock shift, midnight moves one hour in UTC")
        let repeatedDay = date("2026-11-01T04:00:00Z")
        let firstOccurrence = WidgetDate.courseTime(on: repeatedDay, time: "01:30", calendar: zone, repeatedTimePolicy: .first)
        let secondOccurrence = WidgetDate.courseTime(on: repeatedDay, time: "01:30", calendar: zone, repeatedTimePolicy: .last)
        expect(firstOccurrence == date("2026-11-01T05:30:00Z"), "First occurrence of a repeated time")
        expect(secondOccurrence == date("2026-11-01T06:30:00Z"), "Second occurrence of a repeated time")
    }

    static func testShortClassesKeepTheirOwnTransitions(_ basis: ScheduleSnapshot, calendar: Calendar) {
        let dueDate = "2026-10-30"
        let early = CourseSnapshot(id: "early", name: "Early", formattedName: nil, widgetShortName: nil,
                                   teacher: "", position: "", startTime: "08:00", endTime: "09:00",
                                   isSkipped: false, date: dueDate, colorIndex: 0)
        let short = CourseSnapshot(id: "short", name: "Short", formattedName: nil, widgetShortName: nil,
                                   teacher: "", position: "", startTime: "09:04", endTime: "09:08",
                                   isSkipped: false, date: dueDate, colorIndex: 0)
        let snapshot = ScheduleSnapshot(
            semesterStartDate: basis.semesterStartDate, semesterTotalWeeks: basis.semesterTotalWeeks,
            firstDayOfWeek: basis.firstDayOfWeek, dataThroughDate: basis.dataThroughDate,
            courses: [early, short], colors: basis.colors
        )
        let endedEarly = date(dueDate + "T09:00:00Z")
        let startedShort = date(dueDate + "T09:04:00Z")
        let endedShort = date(dueDate + "T09:08:00Z")
        let timeline = snapshot.timelineDates(after: date(dueDate + "T08:50:00Z"), calendar: calendar)
        expect(timeline.contains(endedEarly), "Earlier class disappears as soon as it ends")
        expect(timeline.contains(startedShort), "Short class has an in-progress entry")
        expect(timeline.contains(endedShort), "Short class gets an end entry, too")
        expect(snapshot.day(at: endedEarly, calendar: calendar).remaining.first?.id == short.id,
               "Next widget switches to the short class at the first class's end")
        expect(WidgetDate.isInProgress(short, at: startedShort, calendar: calendar),
               "Short class appears as in progress rather than skipping entirely")
        expect(snapshot.day(at: endedShort, calendar: calendar).remaining.isEmpty,
               "No ended course lingers")
    }

    static func testSnapshotRefresh(_ snapshot: ScheduleSnapshot) throws {
        let directory = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: directory) }
        let url = directory.appendingPathComponent(ScheduleSnapshot.filename)
        try JSONEncoder().encode(snapshot).write(to: url, options: .atomic)
        let written = WidgetDate.calendar().date(from: DateComponents(year: 2026, month: 10, day: 30, hour: 12))!
        try FileManager.default.setAttributes([.modificationDate: written], ofItemAtPath: url.path)
        let initial = try ScheduleSnapshot.load(from: url)
        expect(initial == snapshot, "Snapshot loader reads the first valid file")

        let refreshed = ScheduleSnapshot(
            semesterStartDate: snapshot.semesterStartDate, semesterTotalWeeks: snapshot.semesterTotalWeeks,
            firstDayOfWeek: snapshot.firstDayOfWeek, dataThroughDate: "2026-11-04",
            courses: Array(snapshot.courses.dropFirst()),
            colors: [CourseColorSnapshot(lightArgb: "FFFF0000", darkArgb: "FFFF00FF")]
        )
        try JSONEncoder().encode(refreshed).write(to: url, options: .atomic)
        try FileManager.default.setAttributes([.modificationDate: written], ofItemAtPath: url.path)
        let newlyLoaded = try ScheduleSnapshot.load(from: url)
        expect(newlyLoaded == refreshed && newlyLoaded != initial, "New data and color writes are loaded after a timeline refresh")
        var legacy = refreshed
        legacy.dataThroughDate = "2026-12-03"
        try JSONEncoder().encode(legacy).write(to: url, options: .atomic)
        try FileManager.default.setAttributes([.modificationDate: written], ofItemAtPath: url.path)
        let bounded = try ScheduleSnapshot.load(from: url)
        expect(bounded.dataThroughDate == "2026-11-05", "Old 35-day snapshots contain only seven days")

    }

    static func loadFixture() throws -> ScheduleSnapshot {
        let palette = (0..<24).map { index in
            CourseColorSnapshot(
                lightArgb: String(format: "FF0000%02X", index),
                darkArgb: String(format: "FF1000%02X", index)
            )
        }
        let paletteJSON = String(decoding: try JSONEncoder().encode(palette), as: UTF8.self)
        let json = #"""
        {
          "semesterStartDate":"2026-10-28", "semesterTotalWeeks":2, "firstDayOfWeek":1,
          "dataThroughDate":"2026-11-02",
          "courses":[
            {
              "id":"physics", "name":"大学物理（上）", "formattedName":"大学物理(上)", "widgetShortName":" 物理课\n",
              "teacher":"张老师", "position":"A203", "startTime":"08:30", "endTime":"09:15", "isSkipped":false,
              "date":"2026-10-30", "colorIndex":23
            },
            {
              "id":"digital", "name":"数字电路（实验）", "teacher":"", "position":"B201",
              "startTime":"10:30", "endTime":"11:15", "isSkipped":false, "date":"2026-10-30", "colorIndex":2
            },
            {
              "id":"english", "name":"大学英语（听说）", "widgetShortName":" \t ", "teacher":"李老师", "position":"",
              "startTime":"12:30", "endTime":"", "isSkipped":false, "date":"2026-10-30", "colorIndex":24
            },
            {
              "id":"math", "name":"工程数学（上）", "widgetShortName":null, "teacher":"", "position":"",
              "startTime":"14:00", "endTime":"15:00:00", "isSkipped":false, "date":"2026-10-31", "colorIndex":0
            },
            {
              "id":"skipped", "name":"停课", "teacher":"", "position":"",
              "startTime":"13:45", "endTime":"15:00", "isSkipped":true, "date":"2026-10-30", "colorIndex":-1
            },
            {
              "id":"project", "name":"课程设计", "teacher":"赵老师", "position":"机房",
              "startTime":"16:30", "endTime":"17:00", "isSkipped":false, "date":"2026-11-01", "colorIndex":5
            }
          ],
          "colors": \#(paletteJSON)
        }
        """#
        return try JSONDecoder().decode(ScheduleSnapshot.self, from: Data(json.utf8))
    }

    static func date(_ value: String) -> Date {
        ISO8601DateFormatter().date(from: value)!
    }

    static func expect(_ condition: @autoclosure () -> Bool, _ message: String) {
        precondition(condition(), message)
    }
}
