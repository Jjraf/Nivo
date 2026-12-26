# Mapbox loads parts of itself by name from native code.
-keep class com.mapbox.** { *; }
-dontwarn com.mapbox.**
