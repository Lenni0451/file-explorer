plugins {
    id("fe.jvm.library")
}

dependencies {
    api(project(":server:common"))
    implementation(libs.ktor.server.core)
    implementation(libs.ktor.server.cio)

    testImplementation(project(":vfs:local-io"))
    testImplementation(libs.ktor.server.test.host)
}
