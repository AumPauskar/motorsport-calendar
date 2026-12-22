# Keep JobService and AppWidget components instantiated by the OS
-keep class com.beetstop.calendar.sync.ScheduleSyncJobService { *; }
-keep class com.beetstop.calendar.widget.** { *; }
