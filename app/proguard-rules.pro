# Keep FileProvider and foreground service classes if referenced dynamically
-keep class androidx.core.content.FileProvider { *; }
-keep class com.nagi.storagemanger.service.SdMoveService { *; }