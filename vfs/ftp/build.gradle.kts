plugins {
    id("fe.jvm.library")
}

dependencies {
    api(project(":vfs:remote"))
    implementation(libs.commons.net)

    testImplementation(libs.ftpserver.core)
}
