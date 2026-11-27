plugins {
    id("fe.jvm.library")
}

dependencies {
    api(project(":vfs:api"))
    implementation(project(":vfs:archive"))
    implementation(libs.zip4j)
    implementation(libs.commons.compress)
    implementation(libs.xz)
    implementation(libs.javax.inject)
    testImplementation(project(":vfs:local-io"))
    testImplementation(project(":vfs:archive"))
}
