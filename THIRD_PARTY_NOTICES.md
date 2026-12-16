# Third-party notices and distribution review

The repository's [MIT license](LICENSE) covers NOVA's original code. The APK includes code governed by separate licenses.

| Runtime component | Declared version | License and evidence |
| --- | --- | --- |
| TeamNewPipe NewPipeExtractor | v0.26.5 | GNU GPL v3, [license at the pinned tag](https://github.com/TeamNewPipe/NewPipeExtractor/blob/v0.26.5/LICENSE) and [source](https://github.com/TeamNewPipe/NewPipeExtractor/tree/v0.26.5) |
| Square OkHttp | 4.12.0 | Apache 2.0, [license at the pinned tag](https://github.com/square/okhttp/blob/parent-4.12.0/LICENSE.txt) and [published POM](https://repo.maven.apache.org/maven2/com/squareup/okhttp3/okhttp/4.12.0/okhttp-4.12.0.pom) |
| AndroidX WorkManager runtime | 2.12.0 | Apache 2.0, [published POM](https://dl.google.com/dl/android/maven2/androidx/work/work-runtime/2.12.0/work-runtime-2.12.0.pom) and [source](https://android.googlesource.com/platform/frameworks/support/+/androidx-main/work/) |
| Smart Exception Java | 0.2.1 | BSD 3-Clause per [Maven Central](https://central.sonatype.com/artifact/com.arthenica/smart-exception-java/0.2.1). Required by the FFmpegKit Java wrapper. |
| FFmpegKit Maintained Full | 8.1.7 | LGPL v3 in the [exact AAR's published POM](https://central.sonatype.com/artifact/dev.ffmpegkit-maintained/ffmpeg-kit-full/8.1.7). See the maintainer's [corresponding-source records](https://github.com/ffmpegkit-maintained/ffmpeg/blob/main/docs/CORRESPONDING-SOURCE.md). |
| Desugared JDK NIO libraries | 2.1.5 | [Upstream license](https://github.com/google/desugar_jdk_libs/blob/master/LICENSE) and [OpenJDK notices](https://github.com/google/desugar_jdk_libs/tree/master/third_party/openjdk), including GPL v2 with the Classpath Exception where applicable. Match notices to shipped DEX. |

## Resolved release dependencies

[Build APK run 47928963079](https://github.com/MohammedEmad333/NOVADownloader/actions/runs/47928963079) for main commit `4c605d75b93aeece6010fc5ca5f17968c8493e77` records the resolved `releaseRuntimeClasspath` and the actual native entries in the unsigned APK. Its `release-dependency-evidence` artifact reports 52 unique selected runtime coordinates (including BOMs and platform modules) and 20 native entries. The direct runtime dependencies are listed above; the desugaring library is declared separately from this graph. The additional selected coordinates below reflect the WorkManager 2.12.0 upgrade and other current resolution results. A dependency graph is not a list of every class or notice actually packaged in DEX. Check component notices against the exact compiled distribution.

| Component | Resolved coordinates | Upstream license or published POM |
| --- | --- | --- |
| AndroidX libraries | `androidx.annotation:annotation-experimental:1.4.1`, `androidx.annotation:annotation-jvm:1.9.1`, `androidx.annotation:annotation:1.9.1`, `androidx.arch.core:core-common:2.2.0`, `androidx.arch.core:core-runtime:2.2.0`, `androidx.collection:collection-jvm:1.4.2`, `androidx.collection:collection:1.4.2`, `androidx.concurrent:concurrent-futures-ktx:1.1.0`, `androidx.concurrent:concurrent-futures:1.1.0`, `androidx.core:core:1.12.0`, `androidx.interpolator:interpolator:1.0.0`, `androidx.lifecycle:lifecycle-common:2.6.2`, `androidx.lifecycle:lifecycle-livedata-core:2.6.2`, `androidx.lifecycle:lifecycle-livedata:2.6.2`, `androidx.lifecycle:lifecycle-runtime:2.6.2`, `androidx.lifecycle:lifecycle-service:2.6.2`, `androidx.profileinstaller:profileinstaller:1.3.0`, `androidx.room:room-common-jvm:2.7.0`, `androidx.room:room-common:2.7.0`, `androidx.room:room-runtime-android:2.7.0`, `androidx.room:room-runtime:2.7.0`, `androidx.sqlite:sqlite-android:2.5.0`, `androidx.sqlite:sqlite-framework-android:2.5.0`, `androidx.sqlite:sqlite-framework:2.5.0`, `androidx.sqlite:sqlite:2.5.0`, `androidx.startup:startup-runtime:1.1.1`, `androidx.tracing:tracing-ktx:1.2.0`, `androidx.tracing:tracing:1.2.0`, `androidx.versionedparcelable:versionedparcelable:1.1.1` | [Apache-2.0](https://android.googlesource.com/platform/frameworks/support/+/androidx-main/LICENSE.txt) |
| FindBugs JSR 305 | `com.google.code.findbugs:jsr305:3.0.2` | [Apache-2.0](https://central.sonatype.com/artifact/com.google.code.findbugs/jsr305/3.0.2) |
| Guava ListenableFuture | `com.google.guava:listenablefuture:1.0` | [Apache-2.0](https://central.sonatype.com/artifact/com.google.guava/listenablefuture/1.0) |
| Protocol Buffers Lite | `com.google.protobuf:protobuf-javalite:4.35.1` | [BSD-3-Clause](https://github.com/protocolbuffers/protobuf/blob/main/LICENSE) |
| Okio | `com.squareup.okio:okio-jvm:3.6.0`, `com.squareup.okio:okio:3.6.0` | [Apache-2.0](https://github.com/square/okio/blob/parent-3.6.0/LICENSE.txt) |
| Kotlin standard libraries | `org.jetbrains.kotlin:kotlin-stdlib-common:2.1.20`, `org.jetbrains.kotlin:kotlin-stdlib-jdk7:1.9.10`, `org.jetbrains.kotlin:kotlin-stdlib-jdk8:1.9.10`, `org.jetbrains.kotlin:kotlin-stdlib:2.1.20` | [Apache-2.0 at 2.1.20](https://github.com/JetBrains/kotlin/blob/v2.1.20/license/LICENSE.txt); [1.9.10](https://github.com/JetBrains/kotlin/blob/v1.9.10/license/LICENSE.txt) |
| Kotlin coroutines | `org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0`, `org.jetbrains.kotlinx:kotlinx-coroutines-bom:1.9.0`, `org.jetbrains.kotlinx:kotlinx-coroutines-core-jvm:1.9.0`, `org.jetbrains.kotlinx:kotlinx-coroutines-core:1.9.0` | [Apache-2.0](https://github.com/Kotlin/kotlinx.coroutines/blob/1.9.0/LICENSE) |
| JetBrains Annotations | `org.jetbrains:annotations:23.0.0` | [Apache-2.0](https://central.sonatype.com/artifact/org.jetbrains/annotations/23.0.0) |
| JSpecify | `org.jspecify:jspecify:1.0.0` | [Apache-2.0](https://github.com/jspecify/jspecify/blob/v1.0.0/LICENSE) |
| NewPipe NanoJSON fork | `com.github.TeamNewPipe:nanojson:e9d656ddb49a412a5a0a5d5ef20ca7ef09549996` | Apache-2.0 source-header evidence at the [selected revision](https://github.com/TeamNewPipe/nanojson/blob/e9d656ddb49a412a5a0a5d5ef20ca7ef09549996/src/main/java/com/grack/nanojson/JsonObject.java); verify all shipped files and required notices |
| jsoup | `org.jsoup:jsoup:1.22.2` | [MIT](https://jsoup.org/license) |
| Rhino and Rhino ScriptEngine | `org.mozilla:rhino-engine:1.8.1`, `org.mozilla:rhino:1.8.1` | [MPL-2.0 with component-specific notices](https://rhino.github.io/license.html) |

The APK contains `libavcodec.so`, `libavdevice.so`, `libavfilter.so`, `libavformat.so`, `libavutil.so`, `libffmpegkit.so`, `libffmpegkit_abidetect.so`, `libswresample.so`, `libswscale.so` for both `arm64-v8a` and `x86_64`. They come from the LGPLv3 FFmpegKit Full AAR, whose source record pins wrapper revision `f81a7d4` and FFmpeg `n8.1.2`. It also contains Android NDK `libc++_shared.so` for both ABIs, associated with [LLVM's Apache-2.0 license with exceptions](https://llvm.org/LICENSE.txt). [FFmpegKit corresponding source](https://github.com/ffmpegkit-maintained/ffmpeg/blob/main/docs/CORRESPONDING-SOURCE.md)

Shared object filenames do not identify every statically linked native codec. Verify the exact build configuration, native dependency revisions and patches, and assemble the required component notices and corresponding source before distributing the candidate. Test-only dependencies are outside the release runtime graph.

## Exact FFmpegKit Full 8.1.7 native audit

[CI #301](https://github.com/MohammedEmad333/NOVADownloader/actions/runs/47696428705) downloaded and inspected the exact [Maven AAR and POM](https://central.sonatype.com/artifact/dev.ffmpegkit-maintained/ffmpeg-kit-full/8.1.7). The AAR SHA-256 is `c3cbc81d498175fd2aa69ee2dfe7dafbf519052a96283c2568fe5b3b16618456` and the POM SHA-256 is `91cb439f013d7ac4f60c3189e008523694fe100afdaa1348a30ee2a16285df2a`. The POM declares LGPLv3 and no Maven dependencies for this coordinate. The AAR contains 20 native entries and 33 license files. The post-WorkManager-upgrade run 47928963079 reproduced these AAR/POM digests, native filenames and configure flags. CI selects the audit version from the actual release runtime report and rejects missing, ambiguous or unresolved FFmpegKit Full coordinates rather than silently inspecting an older version. Both ABI copies of `libavutil.so` show the same external library flags and `--enable-version3`. Neither includes `--enable-gpl` or `--enable-nonfree`; both include `--disable-openssl`. No enable flags for x264, x265, Xvid or vid.stab were found. Presence in the notices directory is recorded separately from evidence of linkage.

Component versions below are the vendor's source pins at [the documented build commit](https://github.com/ffmpegkit-maintained/ffmpeg/commit/f81a7d4fd8344eb819aa55f54168402ff83a9280). The [pinned source list](https://github.com/ffmpegkit-maintained/ffmpeg/blob/f81a7d4fd8344eb819aa55f54168402ff83a9280/android-8.1-lts/scripts/source.sh) identifies the source revisions. A source pin does not by itself establish the full set of vendored changes or prove reproducibility.

| Component | Version | License | Evidence | Distribution obligation |
| --- | --- | --- | --- | --- |
| FFmpegKit JNI and ABI detector | 8.1.7, `f81a7d4` | [LGPL-3.0](https://github.com/ffmpegkit-maintained/ffmpeg/blob/f81a7d4fd8344eb819aa55f54168402ff83a9280/LICENSE) | Maven POM and the matching vendor source record. The AAR contains `res/raw/license.txt`. | Provide the required notices and corresponding source and review relinkability and replacement on Android. |
| FFmpeg libav*, libswresample and libswscale | `n8.1.2` | [LGPLv3 build under `--enable-version3`](https://ffmpeg.org/legal.html) | Both binary configuration strings and the vendor source record. | Supply source and build configuration for the shipped binaries. Review obligations for linked external libraries. |
| NDK libc++ | `r27c` toolchain | [Apache-2.0 with LLVM exceptions](https://llvm.org/LICENSE.txt) | `libc++_shared.so` in both ABIs; r27c appears in the binary configure path. | Match the exact NDK notice and runtime revision to the artifact. |
| Android MediaCodec and zlib | Platform / sysroot version | Android platform API terms; [zlib license](https://zlib.net/zlib_license.html) | Enabled flags; no standalone codec or zlib shared library appears in the AAR. | Confirm how zlib is linked before finalizing redistribution notices. |
| cpu-features | `v0.8.0` | [Apache-2.0](https://github.com/arthenica/cpu_features/blob/v0.8.0/LICENSE) | AAR notice; static linkage unresolved | Retain license and applicable notices. |
| dav1d | `1.2.1` | [BSD-2-Clause](https://github.com/arthenica/dav1d/blob/1.2.1/COPYING) | `--enable-libdav1d` + AAR notice | Retain copyright, terms and disclaimer. |
| expat | `R_2_5_0` | [MIT](https://github.com/arthenica/libexpat/blob/R_2_5_0/expat/COPYING) | AAR notice; static linkage unresolved | Retain copyright and permission text. |
| fontconfig | `2.14.2` | [MIT/X11-style notices](https://github.com/arthenica/fontconfig/blob/2.14.2/COPYING) | `--enable-libfontconfig` + AAR notice | Retain the applicable copyright and permission notices. |
| freetype | `VER-2-13-0` | [FreeType License or GPL-2.0 option](https://github.com/arthenica/freetype2/blob/VER-2-13-0/docs/FTL.TXT) | `--enable-libfreetype` + AAR notice | Document the license option used and retain its required credit and notices. |
| fribidi | `v1.0.13` | [LGPL-2.1](https://github.com/arthenica/fribidi/blob/v1.0.13/COPYING) | `--enable-libfribidi` + AAR notice | Review corresponding source and relinking. |
| harfbuzz | `8.0.1` | [Old MIT, with file-level exceptions](https://github.com/arthenica/harfbuzz/blob/8.0.1/COPYING) | AAR notice; static linkage unresolved | Retain notices, including applicable file exceptions. |
| kvazaar | `v2.2.0` | [BSD-3-Clause](https://github.com/arthenica/kvazaar/blob/v2.2.0/LICENSE) | `--enable-libkvazaar` + AAR notice | Retain notice and disclaimer. |
| lame | `RELEASE__3_100` | [Library GPL v2 (LGPL-2.0 text)](https://github.com/arthenica/lame/blob/RELEASE__3_100/lame/COPYING) | `--enable-libmp3lame` + AAR notice | Review corresponding source and relinking for libmp3lame. |
| libaom | `v3.6.1` | [BSD-2-Clause + AOM patent license](https://github.com/arthenica/libaom/blob/v3.6.1/LICENSE) | `--enable-libaom` + AAR notice | Retain notices and review the applicable patent terms. |
| libass | `0.17.1` | [ISC](https://github.com/arthenica/libass/blob/0.17.1/COPYING) | `--enable-libass` + AAR notice | Retain copyright and permission text. |
| libiconv | `v1.17` | [LGPL-2.1 for libiconv](https://github.com/arthenica/libiconv/blob/v1.17/COPYING.LIB) | `--enable-iconv` + AAR notice | Review source and relinking. The standalone iconv program has separate GPL terms. |
| libilbc | `v3.0.4` | [BSD-3-Clause](https://github.com/arthenica/libilbc/blob/v3.0.4/COPYING) | `--enable-libilbc` + AAR notice | Retain notice and disclaimer. |
| libogg | `v1.3.5` | [BSD-3-Clause](https://github.com/arthenica/ogg/blob/v1.3.5/COPYING) | AAR notice; static linkage unresolved | Retain notice and disclaimer. |
| libpng | `v1.6.40` | [PNG Reference Library License v2 and historical notices](https://github.com/arthenica/libpng/blob/v1.6.40/LICENSE) | AAR notice; static linkage unresolved | Retain applicable notices and license text. |
| libsndfile | `1.2.0` | [LGPL-2.1](https://github.com/arthenica/libsndfile/blob/1.2.0/COPYING) | AAR notice; static linkage unresolved | Confirm linkage and review source/relinking if shipped. |
| libtheora | `v1.1.1` | [BSD-3-Clause](https://github.com/arthenica/theora/blob/v1.1.1/COPYING) | `--enable-libtheora` + AAR notice | Retain notice and disclaimer. |
| libuuid | `libuuid-1.0.3` | [BSD-3-Clause](https://github.com/arthenica/libuuid/blob/libuuid-1.0.3/COPYING) | AAR notice; static linkage unresolved | Retain notice and disclaimer. |
| libvorbis | `v1.3.7` | [BSD-3-Clause](https://github.com/arthenica/vorbis/blob/v1.3.7/COPYING) | `--enable-libvorbis` + AAR notice | Retain notice and disclaimer. |
| libvpx | `v1.13.0` | [BSD-3-Clause + additional patent grant](https://github.com/arthenica/libvpx/blob/v1.13.0/LICENSE) | `--enable-libvpx` + AAR notice | Retain notices and review patent terms. |
| libxml2 | `v2.11.4` | [MIT](https://github.com/arthenica/libxml2/blob/v2.11.4/Copyright) | `--enable-libxml2` + AAR notice | Retain copyright and permission text. |
| opencore-amr | `v0.1.6` | [Apache-2.0](https://github.com/arthenica/opencore-amr/blob/v0.1.6/LICENSE) | `--enable-libopencore-amrnb` + AAR notice | Retain license and applicable notices. |
| openh264 | `v2.3.1` | [BSD-2-Clause source license](https://github.com/arthenica/openh264/blob/v2.3.1/LICENSE) | `--enable-libopenh264` + AAR notice | Retain notices and review AVC patent obligations for this vendor-built binary. |
| opus | `v1.4` | [BSD-3-Clause + patent notices](https://github.com/arthenica/opus/blob/v1.4/COPYING) | `--enable-libopus` + AAR notice | Retain notices and review patent terms. |
| SDL2 | `release-2.0.8` | [Zlib](https://github.com/arthenica/SDL/blob/release-2.0.8/COPYING.txt) | `--enable-sdl2` + AAR notice | Retain applicable notices and identify modifications as required. |
| shine | `3.1.1` | [Library GPL v2 (LGPL-2.0 text)](https://github.com/arthenica/shine/blob/3.1.1/COPYING) | `--enable-libshine` + AAR notice | Review corresponding source and relinking. |
| snappy | `1.1.9` | [BSD-3-Clause](https://github.com/arthenica/snappy/blob/1.1.9/COPYING) | `--enable-libsnappy` + AAR notice | Retain notices. Benchmark fixtures carry separate terms. |
| soxr | `0.1.3` | [LGPL-2.1-or-later](https://github.com/arthenica/soxr/blob/0.1.3/LICENCE) | `--enable-libsoxr` + AAR notice | Review corresponding source and relinking. |
| speex | `Speex-1.2.1` | [BSD-3-Clause](https://github.com/arthenica/speex/blob/Speex-1.2.1/COPYING) | `--enable-libspeex` + AAR notice | Retain notice and disclaimer. |
| twolame | `0.4.0` | [LGPL-2.1](https://github.com/arthenica/twolame/blob/0.4.0/COPYING) | `--enable-libtwolame` + AAR notice | Review corresponding source and relinking. |
| vo-amrwbenc | `v0.1.3` | [Apache-2.0](https://github.com/arthenica/vo-amrwbenc/blob/v0.1.3/COPYING) | `--enable-libvo-amrwbenc` + AAR notice | Retain license and applicable notices. |
| zimg | `release-3.0.5` | [WTFPL v2](https://github.com/arthenica/zimg/blob/release-3.0.5/COPYING) | `--enable-libzimg` + AAR notice | Record upstream notices and check file-level exceptions. |

The presence of OpenH264 deserves separate review. The source license is BSD, and the Maven Full bundle is a vendor build; do not assume the Cisco patent arrangement for Cisco-distributed binaries covers it. Review the [Cisco binary license](https://www.openh264.org/BINARY_LICENSE.txt) and the recorded AOM, Opus and WebM patent terms before public distribution.

The evidence does not establish a GPL-enabled FFmpeg build. GPLv3 NewPipeExtractor remains in the APK. FreeType's GPL alternative and standalone tools' terms require distinguishing the actual library artifacts from other upstream files. The exact linked versions of notice-only dependencies, all vendor patches, the complete toolchain/link inputs and component-by-component source and notice fulfillment still require maintainer/legal review. The vendor supplies a [corresponding-source index](https://github.com/ffmpegkit-maintained/ffmpeg/blob/main/docs/CORRESPONDING-SOURCE.md); the audit did not establish a complete NOVA distribution source bundle or a tested relinking and installation procedure.

## Distribution gates

- Have the maintainer obtain human licensing review for the compiled APK that links NewPipeExtractor. Review the GPLv3 terms for distribution of the combined work, provision of complete corresponding source and build files, and notices and licensing for recipients.
- Review LGPLv3 combined-work requirements for the exact FFmpegKit Full binaries, including corresponding source, notices and license texts, and a practical way to use a modified LGPL library where required. Preserve any applicable license exceptions and third-party notices.
- Keep the original repository license unless the owner makes a separate licensing decision. Treat the checklist above as open until release evidence covers the actual APK.

## Upgrade review

NewPipeExtractor v0.27.1 changes SoundCloud stream handling and Bandcamp behavior. FFmpegKit's newer 8.1 builds change native artifact packaging. The current candidate retains NewPipeExtractor v0.26.5 and FFmpegKit Full 8.1.7. WorkManager 2.12.0 is already integrated. Review provider behavior, native ABIs, codec acceptance and exact distribution evidence before another runtime upgrade. [NewPipe release notes](https://github.com/TeamNewPipe/NewPipeExtractor/releases/tag/v0.27.1) · [FFmpegKit release notes](https://github.com/ffmpegkit-maintained/ffmpeg/releases)
