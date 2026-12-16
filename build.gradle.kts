import org.jetbrains.intellij.platform.gradle.TestFrameworkType

plugins {
    id("java")
    // 2025.3 이상을 타깃하려면 2.10.4 이상이 필요합니다.
    id("org.jetbrains.intellij.platform") version "2.18.1"
}

group = providers.gradleProperty("pluginGroup").get()
version = providers.gradleProperty("pluginVersion").get()

repositories {
    mavenCentral()
    intellijPlatform { defaultRepositories() }
}

dependencies {
    intellijPlatform {
        // 2025.3 부터 IntelliJ IDEA 는 Community/Ultimate 가 합쳐진 통합 배포입니다.
        // 그래서 IC/IU 구분 없이 intellijIdea() 하나만 씁니다.
        intellijIdea(providers.gradleProperty("platformVersion"))

        testFramework(TestFrameworkType.Platform)
    }
    testImplementation("junit:junit:4.13.2")
}

// JavaScript / CSS 플러그인은 컴파일에 필요하지 않습니다.
// WsJsCompletionContributor 는 플랫폼 클래스만 씁니다.
// JS 지원은 plugin.xml 의 <depends optional="true">JavaScript</depends> 로
// 런타임에만 연결됩니다. 그래서 bundledPlugin() 선언이 없습니다.

java {
    // IntelliJ Platform 2025.x 는 JDK 21 로 만들어졌습니다.
    // toolchain 으로 지정하면 Gradle 이 실행 중인 JVM 과 무관하게
    // JDK 21 을 찾거나(없으면 settings.gradle.kts 의 foojay resolver 로 내려받아) 씁니다.
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
}

intellijPlatform {
    pluginConfiguration {
        name = "WebSquare Studio for IntelliJ"
        ideaVersion {
            sinceBuild = providers.gradleProperty("sinceBuild")
        }
    }
    buildSearchableOptions = false
}

tasks.withType<JavaCompile> {
    options.encoding = "UTF-8"
}

tasks.test {
    // 테스트 샌드박스에는 번들 플러그인이 전부 올라갑니다. 그중 Vue 플러그인이
    // 테스트 배치에서 초기화에 실패해 로그 오류를 내고, 테스트 프레임워크가 그걸
    // 실패로 셉니다(우리 코드와 무관). 우리 플러그인(과 필수 의존)만 올립니다.
    systemProperty("idea.load.plugins.id", "com.websquare.idea")
    // 화면 그림을 떠 보려면: ./gradlew test -Pws.panelShot=/경로/panel.png
    providers.gradleProperty("ws.panelShot").orNull?.let { systemProperty("ws.panelShot", it) }
}
