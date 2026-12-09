pluginManagement {
    repositories {
        google()
        mavenCentral()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google {
            // 沙箱出口代理给 dl.google.com 的 MITM 证书链 JDK 校验不过
            // （signature check failed），问它要新依赖会直接失败且不再试
            // 别的仓库；不在 Google 仓库的依赖不要走这里。
            content {
                excludeGroup("com.microsoft.onnxruntime")
            }
        }
        mavenCentral()
    }
}
rootProject.name = "Camera"
include(":app")
