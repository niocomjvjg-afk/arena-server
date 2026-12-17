package com.apktrial.app.network

import android.content.Context

object WorkflowTemplate {
    fun getYml(context: Context): String = YAML

    val YAML = """
name: Build APK
on:
  workflow_dispatch: {}
  push:
    paths:
      - 'project.zip'

jobs:
  build:
    runs-on: ubuntu-latest
    timeout-minutes: 45
    steps:
      - name: Checkout
        uses: actions/checkout@v4
      - name: Unzip project
        run: |
          rm -rf project
          mkdir -p project
          unzip -o project.zip -d project
          echo "Project files:"
          find project -maxdepth 3 -type f | sort | sed -n '1,120p'
      - name: Set up Java
        uses: actions/setup-java@v5
        with:
          java-version: '17'
          distribution: 'temurin'
          cache: gradle
      - name: Locate Gradle project
        id: locate
        shell: bash
        run: |
          set -e
          ROOT=${'$'}(find project -name gradlew -type f -print -quit | xargs -r dirname)
          if [ -z "${'$'}ROOT" ]; then
            echo "ERROR: gradlew not found in the ZIP. It must be a full Android Studio project with Gradle Wrapper."
            exit 20
          fi
          echo "root=${'$'}ROOT" >> "${'$'}GITHUB_OUTPUT"
          echo "Gradle root: ${'$'}ROOT"
      - name: Build with Gradle
        working-directory: ${'$'}{{ steps.locate.outputs.root }}
        shell: bash
        run: |
          set -o pipefail
          chmod +x gradlew
          ./gradlew assembleDebug --build-cache --parallel --stacktrace
      - name: Collect APK
        shell: bash
        run: |
          set -e
          mkdir -p output
          find "${'$'}{{ steps.locate.outputs.root }}" -type f -path '*/build/outputs/apk/**/*.apk' -exec cp -v {} output/ \;
          if ! compgen -G 'output/*.apk' > /dev/null; then
            echo "ERROR: Build finished, but no APK file was found in build/outputs/apk."
            exit 21
          fi
      - name: Upload APK
        uses: actions/upload-artifact@v4
        with:
          name: built-apk_${'$'}{{ github.run_id }}
          path: output/*.apk
          if-no-files-found: error
"""
}
