# Точка возврата: настоящий Android APK

Это нативный Android проект на Java, без веб версии внутри.
Приложение отмечает текущую точку по GPS, сохраняет точки на телефоне
и ведёт обратно большой стрелкой по азимуту и компасу.
Карта в первой версии заменена радаром: стрелка, кольца расстояния,
север и трек прогулки. Радар работает без интернета.

## Как получить готовый APK через GitHub

1. Создай репозиторий на GitHub, например TochkaVozvrata.
2. Распакуй архив проекта на компьютере.
3. Загрузи в репозиторий содержимое папки проекта:
   settings.gradle, build.gradle, gradle.properties,
   папку app и этот README.
4. Проверь, что в репозитории есть файл
   .github/workflows/build-apk.yml
   Если папка .github не загрузилась, создай файл вручную:
   Add file, Create new file, имя файла:
   .github/workflows/build-apk.yml
   и вставь в него текст workflow из раздела ниже.
5. Открой вкладку Actions. Сборка Build APK запустится сама
   после загрузки файлов. Если не запустилась, нажми
   Build APK, затем Run workflow.
6. Дождись зелёной галочки. APK сам опубликуется в разделе
   Releases справа на главной странице репозитория.
7. Открой Releases, затем Tochka Vozvrata v1.0 и скачай app-debug.apk.
   Прямая ссылка будет вида:
   https://github.com/ТВОЙ_ЛОГИН/TochkaVozvrata/releases/download/v1.0/app-debug.apk
   Запасной вариант: в завершённой сборке внизу в Artifacts
   лежит TochkaVozvrata-APK, внутри zip тот же app-debug.apk.
   Это настоящий устанавливаемый APK, подписанный debug ключом.
8. Перекинь app-debug.apk на телефон, открой его и разреши
   установку из этого источника, если Android спросит.

## Текст workflow, если файл надо создать вручную

```yaml
name: Build APK

on:
  push:
  workflow_dispatch:

jobs:
  build:
    runs-on: ubuntu-latest
    permissions:
      contents: write
    steps:
      - name: Checkout
        uses: actions/checkout@v4

      - name: Set up JDK 17
        uses: actions/setup-java@v4
        with:
          distribution: temurin
          java-version: '17'

      - name: Set up Gradle
        uses: gradle/actions/setup-gradle@v5
        with:
          gradle-version: '8.9'

      - name: Build debug APK
        run: gradle assembleDebug --stacktrace

      - name: Upload APK artifact
        uses: actions/upload-artifact@v4
        with:
          name: TochkaVozvrata-APK
          path: app/build/outputs/apk/debug/app-debug.apk
          if-no-files-found: error

      - name: Publish APK to Release
        uses: softprops/action-gh-release@v3
        with:
          tag_name: v1.0
          name: Tochka Vozvrata v1.0
          files: app/build/outputs/apk/debug/app-debug.apk
          fail_on_unmatched_files: true
```

## Как собрать в Android Studio

1. Открой папку проекта в Android Studio.
2. Дождись синхронизации Gradle.
3. Меню Build, затем Build App Bundle(s) / APK(s), затем Build APK(s).
4. Готовый файл будет в app/build/outputs/apk/debug/app-debug.apk

## Проверка на телефоне

1. Открой приложение и нажми «Включить GPS и компас».
2. Разреши геолокацию.
3. Встань у машины, выбери тип точки и нажми «Отметить здесь».
4. Отойди на 50 или 100 метров и нажми «Вести обратно».
5. Держи телефон горизонтально, как компас.
   Если стрелка врёт, покрути телефон восьмёркой.
