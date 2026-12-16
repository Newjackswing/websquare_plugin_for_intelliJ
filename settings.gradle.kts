plugins {
    // Gradle 이 필요한 JDK(여기서는 21)를 자동으로 내려받게 합니다.
    // 이게 없으면 PC 에 JDK 21 이 없을 때 아래 오류로 빌드가 멈춥니다.
    //   Cannot find a Java installation ... matching: {languageVersion=21, ...}
    //   Toolchain download repositories have not been configured.
    // IDE 번들 JetBrains Runtime 은 javac 가 없어 toolchain 으로 인정되지 않습니다.
    // Gradle 9 에서는 반드시 1.0.0 이상을 써야 합니다(0.8.0 은 비호환).
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

rootProject.name = "websquare-intellij"
