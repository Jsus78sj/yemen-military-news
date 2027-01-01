# AndroidX Room, WorkManager, Glance, Firebase and Kotlinx Serialization supply
# consumer rules. The feed uses generated serializers with no reflective models.
# WorkManager also opens this class by stable name from its persisted work specs.
-keepnames class ye.civil.news.NewsSyncWorker
