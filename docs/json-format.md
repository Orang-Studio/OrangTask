# JSON import and export

OrangTask can save everything you own to one JSON file and read it back. You can also write a file
yourself, or ask an assistant to write it, and import many tasks at once.

- **Web and Android**: Settings, Data has both the export and the import.
- **Android backups**: Settings, Data can also save the export to a folder every day or week.
- **API**: `GET /api/user/export` and `POST /api/user/import/orangtask`, with an API key from
  Settings, Integrations.

```bash
curl -X POST https://task.oranges.lt/api/user/import/orangtask \
  -H "Authorization: Bearer <api-key>" \
  -H "Content-Type: application/json" \
  --data @tasks.json
```

The answer tells you how many things were added:

```json
{ "lists": 1, "tasks": 3, "tags": 1, "scratchpads": 1 }
```

## Sample

The tests import this exact sample, so it works as it is.

<!-- sample -->
```json
{
  "format": "orangtask",
  "version": 3,
  "lists": [{ "id": "casa", "name": "Casa", "color": "#f97316" }],
  "tags": [{ "name": "hogar", "color": "#22c55e" }],
  "scratchpads": [{ "title": "Ideas", "content": "hola" }],
  "tasks": [
    {
      "id": "1", "list_id": "casa", "title": "Pagar alquiler", "notes": "nota",
      "priority": "high", "due_date": "2027-01-31T09:00:00-03:00",
      "remind_at": "2027-01-31T09:00:00-03:00",
      "recurrence_rule": "FREQ=MONTHLY;BYMONTHDAY=-1", "tags": ["hogar"]
    },
    { "id": "2", "parent_id": "1", "title": "Guardar recibo" },
    { "id": "3", "title": "Sin lista" }
  ]
}
```

A file with only tasks is fine too:

```json
{ "tasks": [{ "title": "Buy milk" }, { "title": "Call mom", "due_date": "2027-03-14T18:00" }] }
```

## Tasks

| Field | What it is |
| --- | --- |
| `title` | Text, up to 500 characters. Longer text is cut |
| `id` | Any text or number, used only inside the file so subtasks can point to it. Not needed otherwise |
| `list_id` | The `id` of a list in the same file. Without it the task goes to the inbox |
| `parent_id` | The `id` of another task in the file. Makes this one its subtask, in the same list |
| `notes` | Text, up to 20,000 characters |
| `priority` | `none`, `low`, `medium` or `high` |
| `color` | A colour like `#f97316` |
| `status` | `todo`, `doing` or `done` |
| `due_date`, `start_date`, `remind_at` | A date, see below. The phone rings at `remind_at` |
| `recurrence_rule` | An iCalendar RRULE, see below |
| `tags` | A list of tag names. Missing tags are made for you |
| `position` | A whole number, smaller comes first |

### Dates

- `2027-01-31T09:00:00-03:00` is an exact time with its offset. This is the safest form.
- `2027-01-31T09:00` is 09:00 in the timezone of your account.
- `2027-01-31` is the end of that day, 23:59 in the timezone of your account.
- A date that cannot be read is left empty and the task is still added.

Your account timezone is set when you open the website or the app.

### Repeats

| Rule | Meaning |
| --- | --- |
| `FREQ=DAILY` | Every day |
| `FREQ=WEEKLY;BYDAY=MO,TH` | Every Monday and Thursday |
| `FREQ=MONTHLY;BYMONTHDAY=15` | Day 15 of each month |
| `FREQ=MONTHLY;BYMONTHDAY=-1` | The last day of each month |
| `FREQ=MONTHLY;BYMONTHDAY=31` | Day 31, months without it are skipped |
| `FREQ=MONTHLY;BYDAY=1MO` | The first Monday of each month |
| `FREQ=YEARLY` | Every year |

Add `;INTERVAL=2` for every second one, `;COUNT=5` to stop after five, or `;UNTIL=20271231T000000Z`
to stop on a date. A repeating task moves to its next date when you complete it.

## Lists, tags and scratchpads

- **Lists**: `id`, `name` (100 characters), `color` like `#f97316`, `icon`.
- **Tags**: `name` (50 characters), `color`. A tag you already have is reused.
- **Scratchpads**: `title` (200 characters), `content` (20,000 characters).

## Good to know

- An import always adds. Importing the same file twice makes a second copy.
- One file can hold up to 20,000 tasks and 1000 lists, tags and scratchpads each.
- After an import, open the Android app once so it can set the new reminders.
- An export also has your profile and webhooks. The import ignores them. API keys, notification
  settings, sharing and lists owned by other people are not in the file.
- The export has your private tasks in plain text, so keep it somewhere safe.
