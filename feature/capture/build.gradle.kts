plugins {
    id("ivy.feature")
}

android {
    namespace = "com.ivy.capture"
}

dependencies {
    implementation(projects.shared.base)
    implementation(projects.shared.data.core)
    implementation(projects.shared.data.model)
    implementation(projects.shared.domain)
    implementation(projects.shared.ui.core)
    implementation(projects.shared.ui.navigation)
    implementation(projects.widget.balance)

    implementation(libs.androidx.work)
    implementation(libs.kotlinx.serialization.json)
}
