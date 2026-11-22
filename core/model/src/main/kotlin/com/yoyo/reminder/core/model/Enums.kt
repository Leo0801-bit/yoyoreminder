package com.yoyo.reminder.core.model

/** What the user chooses for a reminder (PRD 7.3, 31.2 T5). */
enum class AlertMode { ALARM, RING, SILENT }

/** How the system actually schedules an instance; chosen by the app, never by the user (PRD 6.3 R3.1, T5). */
enum class ScheduleTier { ALARM_CLOCK, EXACT, INEXACT }

/** Time semantics of an event (PRD 3.2, 31.3 C18). */
enum class WallClockMode {
    /** Follows the device's current zone, keeps the local wall-clock time. */
    FLOATING,

    /** Pinned to the event's tzId, keeps the local wall-clock time of that zone. */
    FIXED_ZONE,

    /** An absolute instant that never moves. */
    ABSOLUTE,
}

/** Recurrence kinds that standard RRULE cannot express (PRD 3.1, 31.2 T20). */
enum class RuleKind { NONE, RRULE, LUNAR_YEARLY, LAST_WORKDAY_OF_MONTH, WORKDAYS_ONLY }

enum class SourceType { EVENT, COURSE, HOLIDAY }

/** Failure attribution; UNKNOWN is required because several causes are indistinguishable (PRD 3.6, T23). */
enum class FailReason { PERMISSION_MISSING, POWER_RESTRICTION, PROCESS_KILLED, POWERED_OFF, FORCE_STOPPED, SYSTEM_QUOTA, UNKNOWN }

/** Holiday categories; WORKDAY_SHIFT added and CUSTOM removed in v2.4 (C6, C11). */
enum class HolidayCategory { LEGAL, WORKDAY_SHIFT, TRADITIONAL, SOLAR, SOLAR_TERM }

/** What to do when a leap-month date does not exist in a given lunar year (PRD 29.2). */
enum class LeapPolicy { SKIP, FALLBACK_TO_NORMAL }

enum class EventStatus { ACTIVE, COMPLETED, ARCHIVED }

/** Only INBOX is built in; courses and holidays are sources, not lists (C27). */
enum class ListType { INBOX, NORMAL }

enum class OverrideAction { SKIP, MODIFY, COMPLETE, POSTPONE }

/** How a delivered reminder was acknowledged (PRD 3.6 as revised by T22). */
enum class AckType { OPENED, ACTION_BUTTON, COMPLETED, SNOOZED, DISMISSED }

enum class CourseExceptionType { CANCEL, MOVE, WORKDAY_FOLLOW }

/** Cloud sync state shown to the user (PRD R32.2). */
enum class SyncState { SYNCED, PENDING, FAILED_RETRYING, CONFLICT }

/** Local save state, shown separately from sync state (PRD 30.1). */
enum class SaveState { SAVING, SAVED, SAVE_FAILED }
