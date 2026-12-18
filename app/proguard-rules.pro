# Keep enum names/values persisted in DataStore
-keepclassmembers enum com.loghub.suite.data.model.** {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# Keep DataStore preferences
-keep class androidx.datastore.preferences.** { *; }

# Keep WorkManager CoroutineWorker subclasses instantiated via reflection
-keep class com.loghub.suite.work.AutoUpdateWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
