# 第三方许可证与版权声明

元宝记账使用下列第三方组件。适用 Apache-2.0 的组件共用仓库和 APK 中的完整 [Apache-2.0 许可文本](LICENSE)。各组件的上游版权、专利、商标和归属声明继续适用。

## AndroidX 与 Material 图标

AndroidX 包括 Compose、Material 3、Material 向量图标、Room、SQLite、Annotation、Navigation、Activity、Lifecycle、WebKit 和 Graphics Path。上游版权归 The Android Open Source Project 及相应贡献者，采用 Apache-2.0。AndroidX SQLite 的 framework 实现使用 Android 平台的 SQLite。Graphics Path 1.0.1 自带四种 ABI 的原生库，其原生源码亦保留 Android Open Source Project 的 Apache-2.0 版权头。项目使用上游发布制品。[AndroidX](https://developer.android.com/jetpack/androidx) · [Room 2.7.2](https://developer.android.com/jetpack/androidx/releases/room#2.7.2) · [SQLite 2.5.1](https://developer.android.com/jetpack/androidx/releases/sqlite#2.5.1) · [Annotation 1.9.1](https://developer.android.com/jetpack/androidx/releases/annotation#1.9.1) · [Material 图标](https://github.com/google/material-design-icons/blob/master/LICENSE)

## Kotlin、协程和序列化

Kotlin 标准库的版权归 JetBrains s.r.o. 及 Kotlin Programming Language contributors。Kotlin 协程、序列化及 JetBrains Annotations 的上游版权由 JetBrains s.r.o. 等相应权利人保留，采用 Apache-2.0。[Kotlin 标准库 2.1.21](https://github.com/JetBrains/kotlin/tree/v2.1.21/license) · [Kotlin 协程 1.7.3](https://github.com/Kotlin/kotlinx.coroutines/tree/1.7.3) · [Kotlin 序列化 1.6.3](https://github.com/Kotlin/kotlinx.serialization/tree/v1.6.3) · [JetBrains Annotations](https://github.com/JetBrains/java-annotations)

Kotlin JVM 标准库含源自 GWT 的集合代码（Copyright 2007 Google Inc.）和源自 Guava 的无符号整数实现（Copyright 2011 The Guava Authors），适用 Apache-2.0。部分 JVM 数学函数源自 Boost（Copyright Eric Ford & Hubert Holin 2001），适用下附 Boost Software License 1.0。APK 中的 `kotlin.time` 包含源自 ThreeTen Backport 的代码，适用下附 BSD 3-Clause 许可。[Kotlin 2.1.21 第三方归属](https://github.com/JetBrains/kotlin/blob/v2.1.21/license/README.md)

## 依赖注入与其他库

- Dagger 和 Hilt 2.56.2 的上游版权归 The Dagger Authors，采用 Apache-2.0。[Dagger 2.56.2 许可证](https://github.com/google/dagger/blob/dagger-2.56.2/LICENSE.txt)
- Jakarta Dependency Injection 2.0.1 采用 Apache-2.0。制品内的完整上游 NOTICE 附于下文。[Eclipse Jakarta Dependency Injection](https://github.com/eclipse-ee4j/injection-api)
- javax.inject 1 为 JSR-330 API。Copyright (C) 2009 The JSR-330 Expert Group。采用 Apache-2.0。[版本源码](https://repo.maven.apache.org/maven2/javax/inject/javax.inject/1/javax.inject-1-sources.jar)
- Guava ListenableFuture 1.0。Copyright (C) 2007 The Guava Authors。采用 Apache-2.0。[版本源码](https://repo.maven.apache.org/maven2/com/google/guava/listenablefuture/1.0/listenablefuture-1.0-sources.jar)
- JSpecify 1.0.0。Copyright 2018-2020 The JSpecify Authors. Copyright 2022 The JSpecify Authors. 采用 Apache-2.0。[版本源码](https://repo.maven.apache.org/maven2/org/jspecify/jspecify/1.0.0/jspecify-1.0.0-sources.jar)

## FindBugs JSR 305 3.0.2

Maven POM 声明 Apache-2.0。APK 中的 JSR 305 注解还涉及参考实现的 BSD 3-Clause 版权和许可，下文保留参考实现原文。[JSR 305 上游源码归档](https://storage.googleapis.com/google-code-archive-source/v2/code.google.com/jsr-305/source-archive.zip)

GuardedBy、Immutable、NotThreadSafe 和 ThreadSafe 四个 Java Concurrency in Practice 注解为 Copyright (c) 2005 Brian Goetz，源文件标注 Creative Commons Attribution 2.5 Generic。App 随上游组件使用这些注解。许可证地址为 https://creativecommons.org/licenses/by/2.5/ 。[JSR 305 3.0.2 版本源码](https://repo.maven.apache.org/maven2/com/google/code/findbugs/jsr305/3.0.2/jsr305-3.0.2-sources.jar) · [CC BY 2.5 法律文本](https://creativecommons.org/licenses/by/2.5/legalcode)

## 仓库内第三方构建文件

仓库保留 Gradle Wrapper 的脚本、Wrapper JAR、其中的许可和原有版权头，适用 Apache-2.0。Wrapper 源码归其上游原作者及贡献者。Gradle、编译器和测试工具由构建环境使用。[Gradle 8.7 上游许可](https://github.com/gradle/gradle/blob/v8.7.0/LICENSE)

## 随 Release 解析的组件版本

以下 Maven 坐标来自当前 `releaseRuntimeClasspath` 的解析结果，其中包括用于版本约束的 BOM、多平台元数据和兼容制品。Room 2.7.2 的 `room-ktx` 为兼容入口，其实现随 `room-runtime-android` 提供。`dagger-lint-aar` 携带构建期 Lint 检查。Kotlin 的 `kotlin-stdlib-jdk7` 和 `kotlin-stdlib-jdk8` 1.8.20 是兼容制品，JVM 标准库实现由 `kotlin-stdlib` 2.1.21 提供。[首发逐组件依赖审核](docs/open-source-audit/dependencies.csv)

### androidx.activity

- androidx.activity:activity-compose:1.10.0
- androidx.activity:activity-ktx:1.10.0
- androidx.activity:activity:1.10.0

### androidx.annotation

- androidx.annotation:annotation-experimental:1.4.1
- androidx.annotation:annotation-jvm:1.9.1
- androidx.annotation:annotation:1.9.1

### androidx.arch.core

- androidx.arch.core:core-common:2.2.0
- androidx.arch.core:core-runtime:2.2.0

### androidx.autofill

- androidx.autofill:autofill:1.0.0

### androidx.collection

- androidx.collection:collection-jvm:1.4.4
- androidx.collection:collection-ktx:1.4.4
- androidx.collection:collection:1.4.4

### androidx.compose.animation

- androidx.compose.animation:animation-android:1.7.6
- androidx.compose.animation:animation-core-android:1.7.6
- androidx.compose.animation:animation-core:1.7.6
- androidx.compose.animation:animation:1.7.6

### androidx.compose.foundation

- androidx.compose.foundation:foundation-android:1.7.6
- androidx.compose.foundation:foundation-layout-android:1.7.6
- androidx.compose.foundation:foundation-layout:1.7.6
- androidx.compose.foundation:foundation:1.7.6

### androidx.compose.material3

- androidx.compose.material3:material3-android:1.3.1
- androidx.compose.material3:material3:1.3.1

### androidx.compose.material

- androidx.compose.material:material-icons-core-android:1.7.6
- androidx.compose.material:material-icons-core:1.7.6
- androidx.compose.material:material-icons-extended-android:1.7.6
- androidx.compose.material:material-icons-extended:1.7.6
- androidx.compose.material:material-ripple-android:1.7.6
- androidx.compose.material:material-ripple:1.7.6

### androidx.compose.runtime

- androidx.compose.runtime:runtime-android:1.7.6
- androidx.compose.runtime:runtime-saveable-android:1.7.6
- androidx.compose.runtime:runtime-saveable:1.7.6
- androidx.compose.runtime:runtime:1.7.6

### androidx.compose.ui

- androidx.compose.ui:ui-android:1.7.6
- androidx.compose.ui:ui-geometry-android:1.7.6
- androidx.compose.ui:ui-geometry:1.7.6
- androidx.compose.ui:ui-graphics-android:1.7.6
- androidx.compose.ui:ui-graphics:1.7.6
- androidx.compose.ui:ui-text-android:1.7.6
- androidx.compose.ui:ui-text:1.7.6
- androidx.compose.ui:ui-tooling-preview-android:1.7.6
- androidx.compose.ui:ui-tooling-preview:1.7.6
- androidx.compose.ui:ui-unit-android:1.7.6
- androidx.compose.ui:ui-unit:1.7.6
- androidx.compose.ui:ui-util-android:1.7.6
- androidx.compose.ui:ui-util:1.7.6
- androidx.compose.ui:ui:1.7.6

### androidx.compose

- androidx.compose:compose-bom:2024.12.01

### androidx.concurrent

- androidx.concurrent:concurrent-futures:1.1.0

### androidx.core

- androidx.core:core-ktx:1.15.0
- androidx.core:core-splashscreen:1.0.1
- androidx.core:core:1.15.0

### androidx.customview

- androidx.customview:customview-poolingcontainer:1.0.0
- androidx.customview:customview:1.0.0

### androidx.emoji2

- androidx.emoji2:emoji2:1.3.0

### androidx.fragment

- androidx.fragment:fragment:1.5.1

### androidx.graphics

- androidx.graphics:graphics-path:1.0.1

### androidx.hilt

- androidx.hilt:hilt-navigation-compose:1.2.0
- androidx.hilt:hilt-navigation:1.2.0

### androidx.interpolator

- androidx.interpolator:interpolator:1.0.0

### androidx.lifecycle

- androidx.lifecycle:lifecycle-common-java8:2.8.7
- androidx.lifecycle:lifecycle-common-jvm:2.8.7
- androidx.lifecycle:lifecycle-common:2.8.7
- androidx.lifecycle:lifecycle-livedata-core-ktx:2.8.7
- androidx.lifecycle:lifecycle-livedata-core:2.8.7
- androidx.lifecycle:lifecycle-livedata:2.8.7
- androidx.lifecycle:lifecycle-process:2.8.7
- androidx.lifecycle:lifecycle-runtime-android:2.8.7
- androidx.lifecycle:lifecycle-runtime-compose-android:2.8.7
- androidx.lifecycle:lifecycle-runtime-compose:2.8.7
- androidx.lifecycle:lifecycle-runtime-ktx-android:2.8.7
- androidx.lifecycle:lifecycle-runtime-ktx:2.8.7
- androidx.lifecycle:lifecycle-runtime:2.8.7
- androidx.lifecycle:lifecycle-viewmodel-android:2.8.7
- androidx.lifecycle:lifecycle-viewmodel-compose-android:2.8.7
- androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7
- androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.7
- androidx.lifecycle:lifecycle-viewmodel-savedstate:2.8.7
- androidx.lifecycle:lifecycle-viewmodel:2.8.7

### androidx.loader

- androidx.loader:loader:1.0.0

### androidx.navigation

- androidx.navigation:navigation-common-ktx:2.8.5
- androidx.navigation:navigation-common:2.8.5
- androidx.navigation:navigation-compose:2.8.5
- androidx.navigation:navigation-runtime-ktx:2.8.5
- androidx.navigation:navigation-runtime:2.8.5

### androidx.profileinstaller

- androidx.profileinstaller:profileinstaller:1.4.0

### androidx.room

- androidx.room:room-common-jvm:2.7.2
- androidx.room:room-common:2.7.2
- androidx.room:room-ktx:2.7.2
- androidx.room:room-runtime-android:2.7.2
- androidx.room:room-runtime:2.7.2

### androidx.savedstate

- androidx.savedstate:savedstate-ktx:1.2.1
- androidx.savedstate:savedstate:1.2.1

### androidx.sqlite

- androidx.sqlite:sqlite-android:2.5.1
- androidx.sqlite:sqlite-framework-android:2.5.1
- androidx.sqlite:sqlite-framework:2.5.1
- androidx.sqlite:sqlite:2.5.1

### androidx.startup

- androidx.startup:startup-runtime:1.1.1

### androidx.tracing

- androidx.tracing:tracing:1.2.0

### androidx.versionedparcelable

- androidx.versionedparcelable:versionedparcelable:1.1.1

### androidx.viewpager

- androidx.viewpager:viewpager:1.0.0

### androidx.webkit

- androidx.webkit:webkit:1.14.0

### com.google.code.findbugs

- com.google.code.findbugs:jsr305:3.0.2

### com.google.dagger

- com.google.dagger:dagger-lint-aar:2.56.2
- com.google.dagger:dagger:2.56.2
- com.google.dagger:hilt-android:2.56.2
- com.google.dagger:hilt-core:2.56.2

### com.google.guava

- com.google.guava:listenablefuture:1.0

### jakarta.inject

- jakarta.inject:jakarta.inject-api:2.0.1

### javax.inject

- javax.inject:javax.inject:1

### org.jetbrains.kotlin

- org.jetbrains.kotlin:kotlin-stdlib-common:2.1.21
- org.jetbrains.kotlin:kotlin-stdlib-jdk7:1.8.20
- org.jetbrains.kotlin:kotlin-stdlib-jdk8:1.8.20
- org.jetbrains.kotlin:kotlin-stdlib:2.1.21

### org.jetbrains.kotlinx

- org.jetbrains.kotlinx:kotlinx-coroutines-android:1.7.3
- org.jetbrains.kotlinx:kotlinx-coroutines-bom:1.7.3
- org.jetbrains.kotlinx:kotlinx-coroutines-core-jvm:1.7.3
- org.jetbrains.kotlinx:kotlinx-coroutines-core:1.7.3
- org.jetbrains.kotlinx:kotlinx-serialization-bom:1.6.3
- org.jetbrains.kotlinx:kotlinx-serialization-core-jvm:1.6.3
- org.jetbrains.kotlinx:kotlinx-serialization-core:1.6.3

### org.jetbrains

- org.jetbrains:annotations:23.0.0

### org.jspecify

- org.jspecify:jspecify:1.0.0

## Jakarta Dependency Injection 上游 NOTICE

```text
# Notices for Eclipse Jakarta Dependency Injection

This content is produced and maintained by the Eclipse Jakarta Dependency Injection project.

* Project home: https://projects.eclipse.org/projects/cdi.batch

## Trademarks

Jakarta Dependency Injection is a trademark of the Eclipse Foundation.

## Copyright

All content is the property of the respective authors or their employers. For
more information regarding authorship of content, please consult the listed
source code repository logs.

## Declared Project Licenses

This program and the accompanying materials are made available under the terms
of the Apache License, Version 2.0 which is available at
https://www.apache.org/licenses/LICENSE-2.0.

SPDX-License-Identifier: Apache-2.0

## Source Code

The project maintains the following source code repositories:

https://github.com/eclipse-ee4j/injection-api
https://github.com/eclipse-ee4j/injection-spec
https://github.com/eclipse-ee4j/injection-tck

## Third-party Content

This project leverages the following third party content.

None

## Cryptography

None
```

## JSR 305 参考实现 BSD 许可原文

```text
Copyright (c) 2007-2009, JSR305 expert group
All rights reserved.

http://www.opensource.org/licenses/bsd-license.php

Redistribution and use in source and binary forms, with or without 
modification, are permitted provided that the following conditions are met:

    * Redistributions of source code must retain the above copyright notice, 
      this list of conditions and the following disclaimer.
    * Redistributions in binary form must reproduce the above copyright notice, 
      this list of conditions and the following disclaimer in the documentation 
      and/or other materials provided with the distribution.
    * Neither the name of the JSR305 expert group nor the names of its 
      contributors may be used to endorse or promote products derived from 
      this software without specific prior written permission.

THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS" 
AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, 
THE IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE 
ARE DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT OWNER OR CONTRIBUTORS BE 
LIABLE FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR 
CONSEQUENTIAL DAMAGES (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF 
SUBSTITUTE GOODS OR SERVICES; LOSS OF USE, DATA, OR PROFITS; OR BUSINESS 
INTERRUPTION) HOWEVER CAUSED AND ON ANY THEORY OF LIABILITY, WHETHER IN 
CONTRACT, STRICT LIABILITY, OR TORT (INCLUDING NEGLIGENCE OR OTHERWISE) 
ARISING IN ANY WAY OUT OF THE USE OF THIS SOFTWARE, EVEN IF ADVISED OF THE 
POSSIBILITY OF SUCH DAMAGE.
```

## Boost Software License 1.0 原文

```text
Boost Software License - Version 1.0 - August 17th, 2003

Permission is hereby granted, free of charge, to any person or organization
obtaining a copy of the software and accompanying documentation covered by
this license (the "Software") to use, reproduce, display, distribute,
execute, and transmit the Software, and to prepare derivative works of the
Software, and to permit third-parties to whom the Software is furnished to
do so, all subject to the following:

The copyright notices in the Software and this entire statement, including
the above license grant, this restriction and the following disclaimer,
must be included in all copies of the Software, in whole or in part, and
all derivative works of the Software, unless such copies or derivative
works are solely in the form of machine-executable object code generated by
a source language processor.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE, TITLE AND NON-INFRINGEMENT. IN NO EVENT
SHALL THE COPYRIGHT HOLDERS OR ANYONE DISTRIBUTING THE SOFTWARE BE LIABLE
FOR ANY DAMAGES OR OTHER LIABILITY, WHETHER IN CONTRACT, TORT OR OTHERWISE,
ARISING FROM, OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER
DEALINGS IN THE SOFTWARE.
```

## ThreeTen Backport BSD 3-Clause 许可原文

[Kotlin 2.1.21 随附的 ThreeTen Backport 许可](https://github.com/JetBrains/kotlin/blob/v2.1.21/license/third_party/threetenbp_license.txt)

```text
Copyright (c) 2007-present, Stephen Colebourne & Michael Nascimento Santos.

All rights reserved.

Redistribution and use in source and binary forms, with or without
modification, are permitted provided that the following conditions are met:

* Redistributions of source code must retain the above copyright notice,
  this list of conditions and the following disclaimer.

* Redistributions in binary form must reproduce the above copyright notice,
  this list of conditions and the following disclaimer in the documentation
  and/or other materials provided with the distribution.

* Neither the name of JSR-310 nor the names of its contributors
  may be used to endorse or promote products derived from this software
  without specific prior written permission.

THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS
"AS IS" AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT
LIMITED TO, THE IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR
A PARTICULAR PURPOSE ARE DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT OWNER OR
CONTRIBUTORS BE LIABLE FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL,
EXEMPLARY, OR CONSEQUENTIAL DAMAGES (INCLUDING, BUT NOT LIMITED TO,
PROCUREMENT OF SUBSTITUTE GOODS OR SERVICES; LOSS OF USE, DATA, OR
PROFITS; OR BUSINESS INTERRUPTION) HOWEVER CAUSED AND ON ANY THEORY OF
LIABILITY, WHETHER IN CONTRACT, STRICT LIABILITY, OR TORT (INCLUDING
NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE OF THIS
SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.
```
