# libarchive Android binding

Inkframe uses libarchive-android 1.1.7 from Maven Central. The original AAR SHA-256 is
`060587bbec1b6b79f8b1fd02eebfbe638174d7889a6c3cfd6ce3f34b5da4d46b`.
This local copy removes only `META-INF/com/android/build/gradle/aar-metadata.properties`,
which declares compile SDK 37.2. The manifest declares minimum Android API 21.
Inkframe compiles against API 36. The Java classes, native binaries and shrinker rules
are unchanged. Recheck compatibility and Android SDK requirements when upgrading.

- [Maven artifact](https://central.sonatype.com/artifact/me.zhanghai.android.libarchive/library/1.1.7)
- [Binding source and submodule pins](https://github.com/zhanghai/libarchive-android/tree/v1.1.7)
- [libarchive 3.8.8 source](https://github.com/libarchive/libarchive/tree/7219b0134d771dc4b51bf86b4d01761b87398b1b)

Bundled license texts are in `app/src/main/assets/licenses`. The Android system
provides zlib. The debug build carries all four upstream ABIs. Verify packaged
alignment and compatibility on older devices before release.
