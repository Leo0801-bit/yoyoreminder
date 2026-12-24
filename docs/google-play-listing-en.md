# Google Play English Store Listing & ASO Guide (Yoyo Reminder)

## 1. Core Store Metadata (`en-US`)

- **App Name (max 30 chars)**:
  `Yoyo: Class Schedule & Planner` *(30 chars)*
- **Short Description (max 80 chars)**:
  `College timetable, Canvas .ics sync, AI schedule scanner & reliable alarms.` *(75 chars)*
- **Privacy Policy URL (for Play Console -> App Content -> Privacy Policy)**:
  `https://api.yoyoreminder.cn/privacy-en.html` *(or `https://api.yoyoreminder.cn/privacy.html?lang=en`)*

### Full Description (max 4,000 chars — ASO-optimized)

```text
Yoyo Reminder is a fast, privacy-first college planner, class schedule, and alarm reminder app built for students who never want to miss a lecture, lab, or assignment deadline.

Whether your classes run on MWF 10:00 AM – 10:50 AM, TuTh 2:30 PM – 3:45 PM, or numbered periods, Yoyo keeps your weekly timetable, Canvas deadlines, and daily to-dos in one clean, distraction-free workspace.

KEY FEATURES

• Canvas & Google Calendar .ics Subscription Sync
Paste your Canvas Calendar Feed, Blackboard, Moodle, or Google Calendar .ics / webcal:// link once — Yoyo automatically imports and updates your assignment deadlines (DDLs) and rescheduled classes.

• AI Schedule Scanner (Screenshot, Syllabus PDF & Web)
Snap a screenshot of your student portal (Workday, Banner, PeopleSoft), pick a syllabus PDF, or paste raw schedule text like "CS 101 MWF 10:00 AM - 10:50 AM Gates 104". Yoyo's AI extracts every class, weekday, room, and time into a preview before saving.

• Multilingual AI Scheduling Assistant
Just type naturally in English, Chinese, Spanish, Japanese, Korean, French, or German:
"Add CS 101 every Mon/Wed 10am and remind me 15m before"
"Team meeting next Wednesday at 3 PM — check if it conflicts with my classes"
Yoyo checks your live timetable and stages a confirmation card so nothing is saved without your approval.

• Reliable Alarm-Grade Reminders & DST-Safe Scheduling
Choose silent banners, standard notification chimes, or full-screen continuous alarms for critical exams. Built-in Delivery Health checks and Daylight Saving Time (DST) awareness keep alerts accurate across time zones.

• 100% Local-First Privacy & Zero Ad/Tracking SDKs
Your reminders, notes, and class schedules live locally on your phone with AES field-level encryption. Zero ads, zero analytics SDKs, and an optional Offline Guest Mode that works without an account.
```

---

## 2. Target ASO Keywords Covered

- `class schedule`, `college planner`, `student timetable`, `Canvas .ics`, `WebCal sync`, `AI schedule scanner`, `homework reminder`, `syllabus calendar`, `alarm reminder`.

---

## 3. Authentic US/International Demo Dataset for English Screenshots

Before capturing the 4–6 Google Play screenshots, switch Yoyo Reminder to **Settings → Appearance, Language & Region → Language: English** (which automatically enables **Sunday week start**, **12-hour AM/PM clock**, **MM/DD dates**, **Exact Time class entry**, and hides CN-only portals/ICP/lunar badges), then populate:

### Demo Classes (Active Term: `Fall 2026`)
1. **CS 101: Intro to Computer Science** — `MWF` · `10:00 AM – 10:50 AM` · `Gates Hall 104` · *Remind 15 min before*
2. **MATH 221: Linear Algebra** — `TuTh` · `1:00 PM – 2:15 PM` · `Evans 310` · *Remind 15 min before*
3. **PHYS 141: Physics Lab** — `Wed` · `2:00 PM – 4:50 PM` · `Science Ctr B12` · *Remind 30 min before*
4. **ECON 102: Macroeconomics** — `TuTh` · `10:30 AM – 11:45 AM` · `Wheeler 150`

### Demo Today / Canvas `.ics` Deadlines
- `CS 101 Problem Set 4 (Canvas)` — Today `11:59 PM` · `Alarm`
- `Study Group @ Main Library` — Today `4:30 PM` · `10 min before`
- `Campus Gym — Leg Day` — Tomorrow `6:00 PM`
- `Midterm Exam — Linear Algebra` — Friday `1:00 PM` · `Alarm`

---

## 4. Play Console Data Safety Form Quick Reference

- **Does your app collect or share any of the required user data types?**
  - **Yes** (Email address only, when the user chooses to sign in with email verification; optional because Offline Guest Mode requires no account).
- **Is all of the user data collected by your app encrypted in transit?**
  - **Yes** (HTTPS / TLS).
- **Do you provide a way for users to request that their data is deleted?**
  - **Yes** (In-app: *Settings → Account → Delete Account* deletes the server account immediately; email requests also accepted at `support@yoyoreminder.cn`).
- **Advertising ID / Analytics / Location / Contacts**:
  - **None collected, none shared**.
