# Third-party notices and distribution review

The repository's [MIT license](LICENSE) covers NOVA's original code. The APK includes code governed by separate licenses.

| Runtime component | Declared version | License and evidence |
| --- | --- | --- |
| TeamNewPipe NewPipeExtractor | v0.26.5 | GNU GPL v3, [license at the pinned tag](https://github.com/TeamNewPipe/NewPipeExtractor/blob/v0.26.5/LICENSE) and [source](https://github.com/TeamNewPipe/NewPipeExtractor/tree/v0.26.5) |
| Square OkHttp | 4.12.0 | Apache 2.0, [license at the pinned tag](https://github.com/square/okhttp/blob/parent-4.12.0/LICENSE.txt) and [published POM](https://repo.maven.apache.org/maven2/com/squareup/okhttp3/okhttp/4.12.0/okhttp-4.12.0.pom) |
| AndroidX WorkManager runtime | 2.10.5 | Apache 2.0, [published POM](https://dl.google.com/dl/android/maven2/androidx/work/work-runtime/2.10.5/work-runtime-2.10.5.pom) and [source](https://android.googlesource.com/platform/frameworks/support/+/androidx-main/work/) |
| FFmpegKit Maintained Full | 8.1.7 | LGPL v3 in the [exact AAR's published POM](https://central.sonatype.com/artifact/dev.ffmpegkit-maintained/ffmpeg-kit-full/8.1.7). See the maintainer's [corresponding-source records](https://github.com/ffmpegkit-maintained/ffmpeg/blob/main/docs/CORRESPONDING-SOURCE.md). |
| Desugared JDK NIO libraries | 2.1.5 | [Upstream license](https://github.com/google/desugar_jdk_libs/blob/master/LICENSE) and [OpenJDK notices](https://github.com/google/desugar_jdk_libs/tree/master/third_party/openjdk), including GPL v2 with the Classpath Exception where applicable. Match notices to shipped DEX. |

## Transitive and native inventory

Resolve the actual `releaseRuntimeClasspath` for the candidate and reconcile it with the APK's DEX and native `lib/<abi>/*.so` files. The CI license evidence artifact includes this Gradle graph and a list of native APK entries. The FFmpegKit Full POM and upstream source records are the starting points for auditing its Java dependencies and statically linked native codecs. An AAR's declared license cannot by itself establish the license of each bundled codec. Test-only dependencies are outside the release runtime graph.

The component-by-component transitive and native license reconciliation remains open. Record exact resolved versions, component licenses and copyright notices, native configure flags, source revisions and patches for the shipped ABIs before distributing a candidate.

## Distribution gates

- Have the maintainer obtain human licensing review for the compiled APK that links NewPipeExtractor. Review the GPLv3 terms for distribution of the combined work, provision of complete corresponding source and build files, and notices and licensing for recipients.
- Review LGPLv3 combined-work requirements for the exact FFmpegKit Full binaries, including corresponding source, notices and license texts, and a practical way to use a modified LGPL library where required. Preserve any applicable license exceptions and third-party notices.
- Keep the original repository license unless the owner makes a separate licensing decision. Treat the checklist above as open until release evidence covers the actual APK.

## Upgrade review

NewPipeExtractor v0.27.1 changes SoundCloud stream handling and Bandcamp behavior. FFmpegKit's newer 8.1 builds change native artifact packaging. This branch retains the current runtime versions so provider behavior, native ABIs and codec acceptance can be checked independently before an upgrade. [NewPipe release notes](https://github.com/TeamNewPipe/NewPipeExtractor/releases/tag/v0.27.1) · [FFmpegKit release notes](https://github.com/ffmpegkit-maintained/ffmpeg/releases)
