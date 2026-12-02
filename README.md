# LocalZIP

Локальный, полностью автономный Android-архиватор в стиле Material You (Material Design 3), работающий строго через **Storage Access Framework (SAF)** без сетевых разрешений, рекламы и телеметрии.

## Поддерживаемые форматы (10)

- **Полная поддержка (чтение и запись):** `zip`, `7z`, `tar`, `gz`, `bz2`, `xz`, `lz4`, `zstd`
- **Режим только чтение (просмотр и распаковка):** `iso`, `cab`
- **Редактирование (добавление и удаление файлов):** `zip`, `7z`, `tar`
- **Шифрование AES-256:** `zip` и `7z`
- *RAR намеренно не поддерживается (исключены проприетарные библиотеки).*

---

## Как получить APK

### Вариант 1 — Автоматическая сборка в GitHub Actions (рекомендуется для пользователей без Android Studio)

1. Создайте ключ подписи `my-upload-key.jks` (с алиасом `upload`):
   ```bash
   keytool -genkeypair -v -keystore my-upload-key.jks -keyalg RSA -keysize 2048 -validity 10000 -alias upload
   ```
2. Закодируйте файл `my-upload-key.jks` в Base64:
   - **macOS:** `base64 -i my-upload-key.jks | pbcopy`
   - **Linux:** `base64 -w 0 my-upload-key.jks > keystore.b64`
   - **Windows (PowerShell):** `[Convert]::ToBase64String([IO.File]::ReadAllBytes("my-upload-key.jks")) | Set-Clipboard`
3. В репозитории на GitHub откройте **Settings → Secrets and variables → Actions → New repository secret** и добавьте секреты:
   - `KEYSTORE_BASE64` — строка Base64 из шага 2;
   - `KEYSTORE_PASSWORD` — пароль хранилища (`storepass`), заданный при создании ключа;
   - `KEY_PASSWORD` — пароль ключа (`keypass`, обычно совпадает с паролем хранилища);
   - `KEY_ALIAS` — `upload`.
4. Перейдите во вкладку **Actions** → **Build Signed Release APK** → нажмите **Run workflow** (или отправьте коммит в ветку `main`).
5. После завершения сборки откройте запуск workflow и скачайте артефакт **`7zip-mobile-release`** (внутри находится подписанный `app-release.apk`).

### Вариант 2 — Сборка локально в Android Studio или через терминал

1. Откройте папку проекта в Android Studio (Hedgehog / Iguana / Ladybug или новее) с JDK 17.
2. Положите файл `my-upload-key.jks` в корень проекта и задайте переменные окружения:
   ```bash
   export STORE_PASSWORD="your_store_password"
   export KEY_PASSWORD="your_key_password"
   ```
3. Запустите тесты и сборку:
   ```bash
   ./gradlew test assembleRelease
   ```
4. Готовый подписанный APK появится по пути:
   `app/build/outputs/apk/release/app-release.apk`
