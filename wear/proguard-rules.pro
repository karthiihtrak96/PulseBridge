# Keep all Samsung Health Sensor SDK classes & members for reflection and AIDL IPC
-keepparameternames
-keepattributes Exceptions,InnerClasses,Signature,Deprecated,SourceFile,LineNumberTable,*Annotation*,EnclosingMethod
-keep class com.samsung.android.service.health.tracking.** { *; }
-keep interface com.samsung.android.service.health.tracking.** { *; }
-keep class * implements android.os.Parcelable {
   public static final android.os.Parcelable$Creator *;
}
-keep class com.pulsebridge.core.** { *; }
-dontwarn com.samsung.android.service.health.tracking.**
