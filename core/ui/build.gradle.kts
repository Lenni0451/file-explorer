plugins {
    id("fe.android.library")
    id("fe.android.compose")
}

dependencies {
    api(project(":core:data"))
    api(libs.androidx.core.ktx)
}
