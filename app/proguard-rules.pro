-keep class com.example.preciseclicker.service.RushAccessibilityService { *; }
-keep class com.example.preciseclicker.ui.OverlayLifecycleOwner { *; }
-keep class com.example.preciseclicker.core.AppLog { *; }
-keep class com.example.preciseclicker.core.RushController { *; }
-keep class com.example.preciseclicker.core.TimeSyncEngine { *; }
-keepclassmembers class * {
    @androidx.compose.runtime.Composable <methods>;
}
