<H1 align="center">MojoExtended 1 (a.k.a. MJLauncher)</H1>

<img src="./app_mojo/src/main/res/mipmap-nodpi/ic_launcher.png" align="left" width="150" alt="MojoExtended launcher icon">

[![Android CI](https://github.com/Novz1221/MojoExtended-1.0/actions/workflows/android.yml/badge.svg?branch=v3_openjdk)](https://github.com/Novz1221/MojoExtended-1.0/actions/workflows/android.yml)
[![GitHub commit activity](https://img.shields.io/github/commit-activity/m/Novz1221/MojoExtended-1.0)](https://github.com/Novz1221/MojoExtended-1.0/commits/v3_openjdk/)
[![Discord](https://img.shields.io/discord/1365346109131722753.svg?label=&logo=discord&logoColor=ffffff&color=7389D8&labelColor=6A7EC2)](https://discord.gg/VHdwQFsaGX)

* MojoExtended 1 is a launcher, based on [PojavLauncher](https://github.com/PojavLauncherTeam/PojavLauncher), that allows you to play Minecraft: Java Edition on your Android device!

* It can run almost every version of Minecraft, allowing you to use .jar only installers to install modloaders such as [Forge](https://files.minecraftforge.net/) and [Fabric](http://fabricmc.net/) and mods like [OptiFine](https://optifine.net).

## Navigation

- [Introduction](#introduction)
- [Getting MojoExtended](#getting-mojoextended)
- [Building](#building) 
- [Current roadmap](#current-roadmap) 
- [License](#license) 
- [Contributing](#contributing) 
- [Third party components and licenses](#third-party-components-licenses-and-sources-when-applicable)

## Introduction 
* MojoExtended 1 is a Minecraft: Java Edition launcher for Android based on [PojavLauncher](https://github.com/PojavLauncherTeam/PojavLauncher)
* This launcher can launch almost all available Minecraft versions ranging from rd-132211 to 26.x snapshots (including Combat Test versions). 
* Modding via Forge and Fabric are also supported. 

## Getting MojoExtended

You can get MojoExtended in three ways:

1. Get the prebuilt app from the [releases section](https://github.com/Novz1221/MojoExtended-1.0/releases).

2. Download build artifacts from [GitHub Actions](https://github.com/Novz1221/MojoExtended-1.0/actions/workflows/android.yml). The normal APK and the Java 8/LWJGL 2 package for legacy versions are separate artifacts, each with ARM32 and ARM64 APKs.

3. You can [build](#building) from source.
## Building   
* Build the launcher (it will automatically download all required components)
```
./gradlew :app_mojo:assembleDebug
```
If you are building on Windows:
* Replace `./gradlew` with `.\gradlew.bat`
* Make sure `mojoexec`, `sdl`, `glfw` are symlinked into `app_mojo/src/main/jni/`

## Current roadmap

Checked items are implemented; device compatibility and performance still need validation where noted below.

- [x] Instance management and mrpack/CurseForge ZIP import
- [x] Modpack and mod management tools
- [x] Renderer selection for GL4ES, OpenLTW, and plugins such as MobileGlues
- [x] Custom MojoExtended launcher icon
- [x] Minecraft PLAY widget with a saved instance per widget and an instance picker on first launch
- [x] Screen recording with 25, 30, 45, 60, 90, and 120 FPS options
- [x] Rust recording clock for frame scheduling and audio timestamps, with a Java fallback
- [x] System Vulkan driver selection and experimental PowerVR driver download in Experimental Stuff
- [x] Upstream SDL bindings, LTW GLES setup, ELF architecture checks, and LWJGL 2 architecture mapping updates
- [ ] Validate widget setup, direct launch, and receiver crash fix on Android devices
- [ ] Measure recording performance and audio/video sync across the available FPS options
- [ ] Validate updated SDL input and renderer compatibility on supported devices
- [ ] Vintage Story support
- [ ] Implement common native library standard

Recording still uses Android MediaProjection/MediaCodec; moving timing logic to Rust does not guarantee higher FPS. The PowerVR option is experimental, and its package metadata reports Vulkan 1.3.363 despite the option's requested Vk1.4 label.

[Recomanded Render](https://github.com/Novz1221/MGVr)

[My Other Mod](https://github.com/Novz1221/WebDisplayExtended)

## Known Issues
- Some physical mice may have very slow mouse speed
- On Holy GL4ES, large texture atlases may be distorted (resulting in stretched/blocky textures in modpacks)
- Probably more, that's why we have a bug tracker ;) 

## License
- MojoExtended is licensed under [GNU LGPLv3](https://github.com/MojoLauncher/MojoLauncher/blob/v3_openjdk/LICENSE).

## Contributing
Contributions are welcome! We appreciate any type of contribution, not only code. For example, you can help the wiki shape up. You can help the [translation](https://mojolauncher.ru/translate/translator.html) too!


Any code change to this repository should be submitted as a pull request. The description should explain what the code does and give steps to execute it.

## Third party components, licenses and sources (when applicable)
- [PojavLauncher](https://github.com/PojavLauncherTeam/PojavLauncher): [GNU LGPLv3 License](https://github.com/PojavLauncherTeam/PojavLauncher/blob/v3_openjdk/LICENSE)
- Android Support Libraries: [Apache License 2.0](https://android.googlesource.com/platform/prebuilts/maven_repo/android/+/master/NOTICE.txt).
- [Holy GL4ES](https://github.com/artdeell/gl4es_extra_extra/): [MIT License](https://github.com/ptitSeb/gl4es/blob/master/LICENSE).
- [OpenJDK](https://github.com/PojavLauncherTeam/openjdk-multiarch-jdk8u): [GNU GPLv2 License](https://openjdk.java.net/legal/gplv2+ce.html).
- [GLFW](https://github.com/MojoLauncher/glfw): [zlib license](https://github.com/MojoLauncher/glfw/blob/glfw34/LICENSE.md)
- [SDL](https://github.com/MojoLauncher/MojoSDL): [zlib license](https://github.com/MojoLauncher/MojoSDL/blob/main/LICENSE.txt)
- [LWJGL2-GLFW](https://github.com/MojoLauncher/lwjgl2-glfw): 3-Clause BSD license
- [LWJGL3](https://github.com/LWJGL/lwjgl3): [BSD-3 License](https://github.com/LWJGL/lwjgl3/blob/master/LICENSE.md).
- [mojoexec](https://github.com/MojoLauncher/mojoexec): [MIT License](https://github.com/MojoLauncher/mojoexec/blob/master/LICENSE)
- [Mesa 3D Graphics Library](https://gitlab.freedesktop.org/mesa/mesa): [MIT License](https://docs.mesa3d.org/license.html).
- [pro-grade](https://github.com/pro-grade/pro-grade) (Java sandboxing security manager): [Apache License 2.0](https://github.com/pro-grade/pro-grade/blob/master/LICENSE.txt).
- [Authlib-Injector](https://github.com/yushijinhun/authlib-injector) (Used for authorisation via ely.by): [AGPL-3.0](https://github.com/yushijinhun/authlib-injector/blob/develop/LICENSE).
- [alsoft](https://github.com/kcat/openal-soft/) (Audio output library): [GNU Library General Public License](https://github.com/kcat/openal-soft/blob/master/COPYING) and [Modified PFFFT](https://github.com/kcat/openal-soft/blob/master/LICENSE-pffft).
- [oboe](https://github.com/google/oboe): [Apache License 2.0](https://github.com/google/oboe/blob/main/LICENSE).
- Thanks to [Mineskin](https://mineskin.eu/) for providing Minecraft avatars.
- https://github.com/mostafaalagamy for Metrolist
- https://github.com/Arturo254 for OpenTune
