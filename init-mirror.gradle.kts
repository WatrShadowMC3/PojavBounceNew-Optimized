// 仅用于本机构建：把 Gradle 插件门户指到国内镜像，避免插件解析长时间无响应。
// 不改动项目自身的仓库声明（Loom 初始化后不允许再变更仓库描述，否则会报
// "Cannot mutate content repository descriptor"）。
settingsEvaluated {
    pluginManagement.repositories.apply {
        clear()
        maven { url = uri("https://maven.aliyun.com/repository/gradle-plugin") }
        maven { url = uri("https://maven.aliyun.com/repository/public") }
        maven { url = uri("https://maven.fabricmc.net/") }
        gradlePluginPortal()
    }
}
