# The native library calls the methods of Bridge by name, and finds its own functions by the name of Native.
-keep class com.keitat.driveplayer.engine.Bridge { *; }
-keep class com.keitat.driveplayer.engine.Native { *; }
# They appear in the signatures of those methods.
-keep,allowshrinking interface com.keitat.driveplayer.engine.ByteOrigin
-keep,allowshrinking interface com.keitat.driveplayer.engine.ByteSource
-keep,allowshrinking interface com.keitat.driveplayer.engine.AudioStream
