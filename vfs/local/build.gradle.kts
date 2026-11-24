plugins {
    id("fe.android.library")
    id("fe.android.hilt")
}

dependencies {
    api(project(":vfs:api"))
    api(project(":vfs:local-io"))
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.core.ktx)
}
