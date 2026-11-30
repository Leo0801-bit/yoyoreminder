# R8 rules for the release build. Libraries in use (Hilt, Room, Compose, Navigation, DataStore, Glance,
# kotlinx.serialization, kotlinx.coroutines) ship their own consumer rules; only app-specific needs are listed here.

# Readable crash reports: keep file names and line numbers in stack traces. The obfuscated class/method names are
# mapped back with app/build/outputs/mapping/release/mapping.txt (Android Studio: Analyze Stack Trace / retrace).
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Enum constants are persisted by name (Room columns, DataStore, backups, drafts) and read back with valueOf().
# Keep their names and the values()/valueOf() pair so stored data stays readable across releases.
-keepclassmembers enum com.yoyo.reminder.** {
    <fields>;
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# Stack traces recorded by CrashRecorder keep the exception class names users and developers search for.
-keepnames class * extends java.lang.Throwable
