plugins {
    id("fe.jvm.library")
}

dependencies {
    api(project(":vfs:remote"))
    implementation(libs.sshj)
    implementation(libs.bouncycastle.prov)
    implementation(libs.bouncycastle.pkix)

    testImplementation(libs.sshd.core)
    testImplementation(libs.sshd.sftp)
}

