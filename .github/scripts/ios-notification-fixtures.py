import sqlite3
import sys
from datetime import datetime, timedelta

now = datetime.now().replace(microsecond=0)
scenarios = [
    (91001, "Warm", 120),
    (91002, "Cold", 190),
    (91003, "Stale", 260),
    (91004, "Complete", 335),
    (91005, "Snooze", 395),
]
with sqlite3.connect(sys.argv[1]) as db:
    for todo_id, scenario, delay in scenarios:
        fire = now + timedelta(seconds=delay)
        db.execute(
            """
            INSERT INTO todo_items
              (id, title, dueDate, creationDateTime, isCompleted, flag, notes, location,
               startTime, reminderMode, reminderOffsetMinutes, reminderPersistent, reminderStrong)
            VALUES (?, ?, ?, ?, 0, 0, ?, '', ?, 'BeforeStart', 0, 0, 0)
            """,
            (
                todo_id,
                f"CI {scenario} local reminder",
                fire.date().isoformat(),
                now.isoformat(),
                f"CI {scenario} notification body",
                fire.time().isoformat(),
            ),
        )
        print(f"Fixture {todo_id} {scenario}; scheduled local time {fire.isoformat()}", flush=True)
