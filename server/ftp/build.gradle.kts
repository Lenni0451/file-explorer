plugins {
    id("fe.jvm.library")
}

dependencies {
    api(project(":server:common"))
    implementation(libs.ftpserver.core)

    testImplementation(project(":vfs:local-io"))
    testImplementation(libs.commons.net)
}
