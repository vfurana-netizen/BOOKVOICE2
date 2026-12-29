# Подготовка подписанного релиза BOOKVOICE

## Важно перед созданием ключа

Если BOOKVOICE уже опубликован в Google Play или у вас есть upload key от предыдущего релиза, используйте именно существующий ключ. Новый ключ не заменит старый и может сделать обновление установленного приложения невозможным.

Если приложение ещё не публиковалось и постоянного ключа нет, создайте новый upload keystore на своём компьютере и сохраните резервную копию в безопасном месте. Не отправляйте пароль или файл ключа в чат и не добавляйте их в Git.

## 1. Создать upload keystore (Windows)

Откройте PowerShell в папке, где хотите хранить ключ. Нужен JDK 17 или новее с командой `keytool`.

```powershell
keytool -genkeypair -v -keystore bookvoice-upload.jks -alias bookvoice-upload -keyalg RSA -keysize 4096 -validity 10000
```

Задайте пароль хранилища и ключа. Запишите их в менеджер паролей. Сделайте две резервные копии файла `bookvoice-upload.jks` на защищённых носителях.

## 2. Подготовить значение keystore для GitHub

В PowerShell выполните команду в той же папке. Она помещает Base64-представление ключа в буфер обмена:

```powershell
[Convert]::ToBase64String([IO.File]::ReadAllBytes("$PWD\bookvoice-upload.jks")) | Set-Clipboard
```

Не публикуйте содержимое буфера обмена и не вставляйте его в исходный код.

## 3. Добавить GitHub Actions secrets

В репозитории BOOKVOICE2 откройте **Settings → Secrets and variables → Actions → New repository secret**. Создайте четыре секрета:

| Имя секрета | Значение |
|---|---|
| `BOOKVOICE_KEYSTORE_BASE64` | Base64 из буфера обмена |
| `BOOKVOICE_KEYSTORE_PASSWORD` | Пароль keystore |
| `BOOKVOICE_KEY_ALIAS` | `bookvoice-upload` |
| `BOOKVOICE_KEY_PASSWORD` | Пароль ключа |

Пароли вводятся непосредственно в GitHub Secrets. Не присылайте их в чат.

## 4. Запустить релиз

Откройте **Actions → Android verification and Play release → Run workflow**, выберите ветку `restart/apple-glass-redesign` и вариант `release`.

Workflow:
- проверит наличие всех четырёх секретов;
- восстановит keystore во временной папке runner;
- проверит alias и сертификат;
- соберёт release APK и Google Play AAB;
- проверит подпись APK через `apksigner` и подпись AAB через `jarsigner`;
- сформирует SHA-256 контрольные суммы и загрузит артефакты.

Ожидаемые артефакты: `BOOKVOICE-release-signed-apk`, `BOOKVOICE-google-play-aab` и `BOOKVOICE-release-checksums`.

## 5. Обновление приложения

Подписанный APK можно устанавливать поверх предыдущей установки только если она подписана тем же ключом и имеет совместимый applicationId. Debug APK из CI подписан другим debug-ключом. Если на телефоне стоит debug-сборка, при переходе на первый release APK её придётся удалить; локальные данные приложения при удалении могут быть потеряны. Перед этим сохраните исходные файлы книг.

Для Google Play загружайте AAB. При первой публикации включите Play App Signing и сохраните upload keystore: без него последующие обновления могут стать проблемой.
