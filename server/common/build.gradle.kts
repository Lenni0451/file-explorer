plugins {
    id("fe.jvm.library")
}

dependencies {
    api(project(":vfs:api"))

    testImplementation(project(":vfs:local-io"))
}
