plugins {
    id("fe.jvm.library")
}

dependencies {
    api(project(":vfs:remote"))
    implementation(libs.smbj)
    implementation(libs.dcerpc)
    implementation(libs.bouncycastle.prov)
}

