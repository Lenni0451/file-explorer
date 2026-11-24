plugins {
    id("fe.jvm.library")
}

dependencies {
    api(project(":vfs:api"))
    implementation(libs.javax.inject)
    testImplementation(project(":vfs:local-io"))
}
