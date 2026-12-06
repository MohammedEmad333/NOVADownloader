# Third-party notices and distribution review

The repository's [MIT license](LICENSE) covers NOVA's original code. The APK includes code governed by separate licenses.

| Runtime component | Declared version | License and evidence |
| --- | --- | --- |
| TeamNewPipe NewPipeExtractor | v0.26.5 | GNU GPL v3, [license at the pinned tag](https://github.com/TeamNewPipe/NewPipeExtractor/blob/v0.26.5/LICENSE) and [source](https://github.com/TeamNewPipe/NewPipeExtractor/tree/v0.26.5) |
| Square OkHttp | 4.12.0 | Apache 2.0, [license at the pinned tag](https://github.com/square/okhttp/blob/parent-4.12.0/LICENSE.txt) and [published POM](https://repo.maven.apache.org/maven2/com/squareup/okhttp3/okhttp/4.12.0/okhttp-4.12.0.pom) |
| AndroidX WorkManager runtime | 2.10.5 | Apache 2.0, [published POM](https://dl.google.com/dl/android/maven2/androidx/work/work-runtime/2.10.5/work-runtime-2.10.5.pom) and [source](https://android.googlesource.com/platform/frameworks/support/+/androidx-main/work/) |
| FFmpegKit Maintained Full | 8.1.7 | LGPL v3 in the [exact AAR's published POM](https://central.sonatype.com/artifact/dev.ffmpegkit-maintained/ffmpeg-kit-full/8.1.7). See the maintainer's [corresponding-source records](https://github.com/ffmpegkit-maintained/ffmpeg/blob/main/docs/CORRESPONDING-SOURCE.md). |
| Desugared JDK NIO libraries | 2.1.5 | [Upstream license](https://github.com/google/desugar_jdk_libs/blob/master/LICENSE) and [OpenJDK notices](https://github.com/google/desugar_jdk_libs/tree/master/third_party/openjdk), including GPL v2 with the Classpath Exception where applicable. Match notices to shipped DEX. |

## Resolved release dependencies

[Build APK run #298](https://github.com/MohammedEmad333/NOVADownloader/actions/runs/47660956933) records the resolved `releaseRuntimeClasspath` and the actual native entries in the unsigned APK. The direct dependencies are listed above. The following are the additional resolved coordinates, including BOMs and platform artifacts. Check component notices against the exact compiled distribution.

| Component | Resolved coordinates | Upstream license or published POM |
| --- | --- | --- |
| AndroidX libraries | `androidx.annotation:annotation-experimental:1.4.1`, `androidx.annotation:annotation-jvm:1.6.0`, `androidx.annotation:annotation:1.6.0`, `androidx.arch.core:core-common:2.2.0`, `androidx.arch.core:core-runtime:2.2.0`, `androidx.collection:collection:1.0.0`, `androidx.concurrent:concurrent-futures-ktx:1.1.0`, `androidx.concurrent:concurrent-futures:1.1.0`, `androidx.core:core:1.12.0`, `androidx.interpolator:interpolator:1.0.0`, `androidx.lifecycle:lifecycle-common:2.6.2`, `androidx.lifecycle:lifecycle-livedata-core:2.6.2`, `androidx.lifecycle:lifecycle-livedata:2.6.2`, `androidx.lifecycle:lifecycle-runtime:2.6.2`, `androidx.lifecycle:lifecycle-service:2.6.2`, `androidx.profileinstaller:profileinstaller:1.3.0`, `androidx.room:room-common:2.6.1`, `androidx.room:room-ktx:2.6.1`, `androidx.room:room-runtime:2.6.1`, `androidx.sqlite:sqlite-framework:2.4.0`, `androidx.sqlite:sqlite:2.4.0`, `androidx.startup:startup-runtime:1.1.1`, `androidx.tracing:tracing-ktx:1.2.0`, `androidx.tracing:tracing:1.2.0`, `androidx.versionedparcelable:versionedparcelable:1.1.1` | [Apache-2.0](https://android.googlesource.com/platform/frameworks/support/+/androidx-main/LICENSE.txt) |
| FindBugs JSR 305 | `com.google.code.findbugs:jsr305:3.0.2` | [Apache-2.0](https://central.sonatype.com/artifact/com.google.code.findbugs/jsr305/3.0.2) |
| Guava ListenableFuture | `com.google.guava:listenablefuture:1.0` | [Apache-2.0](https://central.sonatype.com/artifact/com.google.guava/listenablefuture/1.0) |
| Protocol Buffers Lite | `com.google.protobuf:protobuf-javalite:4.35.1` | [BSD-3-Clause](https://github.com/protocolbuffers/protobuf/blob/main/LICENSE) |
| Okio | `com.squareup.okio:okio-jvm:3.6.0`, `com.squareup.okio:okio:3.6.0` | [Apache-2.0](https://github.com/square/okio/blob/parent-3.6.0/LICENSE.txt) |
| Kotlin standard libraries | `org.jetbrains.kotlin:kotlin-stdlib-common:1.9.10`, `org.jetbrains.kotlin:kotlin-stdlib-jdk7:1.9.10`, `org.jetbrains.kotlin:kotlin-stdlib-jdk8:1.9.10`, `org.jetbrains.kotlin:kotlin-stdlib:1.9.10` | [Apache-2.0](https://github.com/JetBrains/kotlin/blob/v1.9.10/license/LICENSE.txt) |
| Kotlin coroutines | `org.jetbrains.kotlinx:kotlinx-coroutines-android:1.7.3`, `org.jetbrains.kotlinx:kotlinx-coroutines-bom:1.7.3`, `org.jetbrains.kotlinx:kotlinx-coroutines-core-jvm:1.7.3`, `org.jetbrains.kotlinx:kotlinx-coroutines-core:1.7.3` | [Apache-2.0](https://github.com/Kotlin/kotlinx.coroutines/blob/1.7.3/LICENSE.txt) |
| JetBrains Annotations | `org.jetbrains:annotations:23.0.0` | [Apache-2.0](https://central.sonatype.com/artifact/org.jetbrains/annotations/23.0.0) |
| jsoup | `org.jsoup:jsoup:1.22.2` | [MIT](https://jsoup.org/license) |
| Rhino and Rhino ScriptEngine | `org.mozilla:rhino-engine:1.8.1`, `org.mozilla:rhino:1.8.1` | [MPL-2.0 with component-specific notices](https://rhino.github.io/license.html) |

The APK contains `libavcodec.so`, `libavdevice.so`, `libavfilter.so`, `libavformat.so`, `libavutil.so`, `libffmpegkit.so`, `libffmpegkit_abidetect.so`, `libswresample.so`, `libswscale.so` for both `arm64-v8a` and `x86_64`. They come from the LGPLv3 FFmpegKit Full AAR, whose source record pins wrapper revision `f81a7d4` and FFmpeg `n8.1.2`. It also contains Android NDK `libc++_shared.so` for both ABIs, associated with [LLVM's Apache-2.0 license with exceptions](https://llvm.org/LICENSE.txt). [FFmpegKit corresponding source](https://github.com/ffmpegkit-maintained/ffmpeg/blob/main/docs/CORRESPONDING-SOURCE.md)

Shared object filenames do not identify every statically linked native codec. Verify the exact build configuration, native dependency revisions and patches, and assemble the required component notices and corresponding source before distributing the candidate. Test-only dependencies are outside the release runtime graph.

## Distribution gates

- Have the maintainer obtain human licensing review for the compiled APK that links NewPipeExtractor. Review the GPLv3 terms for distribution of the combined work, provision of complete corresponding source and build files, and notices and licensing for recipients.
- Review LGPLv3 combined-work requirements for the exact FFmpegKit Full binaries, including corresponding source, notices and license texts, and a practical way to use a modified LGPL library where required. Preserve any applicable license exceptions and third-party notices.
- Keep the original repository license unless the owner makes a separate licensing decision. Treat the checklist above as open until release evidence covers the actual APK.

## Upgrade review

NewPipeExtractor v0.27.1 changes SoundCloud stream handling and Bandcamp behavior. FFmpegKit's newer 8.1 builds change native artifact packaging. This branch retains the current runtime versions so provider behavior, native ABIs and codec acceptance can be checked independently before an upgrade. [NewPipe release notes](https://github.com/TeamNewPipe/NewPipeExtractor/releases/tag/v0.27.1) · [FFmpegKit release notes](https://github.com/ffmpegkit-maintained/ffmpeg/releases)
