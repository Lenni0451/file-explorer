plugins {
    id("fe.jvm.library")
}

dependencies {
    api(project(":vfs:api"))
    implementation(libs.commons.compress)
    implementation(libs.xz)
    implementation(libs.zip4j)
    implementation(libs.junrar)

    testImplementation(project(":vfs:local-io"))
    testImplementation(libs.junit)
    testImplementation(libs.truth)
    testImplementation(libs.kotlinx.coroutines.test)
}
