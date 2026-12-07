<p align="center">
  <img src="app/src/main/res/mipmap-xxxhdpi/ic_launcher.png" width="128" alt="Moongram" />
</p>

<h1 align="center">Moongram</h1>

<p align="center">
  <a href="https://github.com/bitplugg/moongram/actions/workflows/android-build.yml"><img alt="Build" src="https://github.com/bitplugg/moongram/actions/workflows/android-build.yml/badge.svg" /></a>
</p>

<p align="center">
  Мессенджер на базе <a href="https://core.telegram.org/tdlib">TDLib</a> для Android.<br/>
  Полумесяц + самолётик — лунная версия Telegram.
</p>

<p align="center">
  <img alt="Kotlin" src="https://img.shields.io/badge/Kotlin-1.9-7F52FF?logo=kotlin&logoColor=white" />
  <img alt="Min SDK" src="https://img.shields.io/badge/Min%20SDK-23-green" />
  <img alt="Target SDK" src="https://img.shields.io/badge/Target%20SDK-34-blue" />
  <img alt="TDLib" src="https://img.shields.io/badge/TDLib-1.8.64-2AABEE?logo=telegram&logoColor=white" />
  <img alt="License" src="https://img.shields.io/badge/License-MIT-yellow" />
</p>

---

## ⚠️ Статус

Проект в активной разработке. Сейчас реализован **рабочий каркас клиента**:

- ✅ Инициализация TDLib (JNI, `libtdjni.so` для `arm64-v8a` / `armeabi-v7a`)
- ✅ Настройка `api_id` / `api_hash` прямо в приложении
- ✅ Авторизация: телефон → SMS-код → двухфакторный пароль
- ✅ Список чатов, загружаемый из TDLib (живые обновления: новые сообщения,
      переименования, сортировка по последнему сообщению)
- ✅ Экран переписки: чтение истории, отправка с подтверждением доставки,
      входящие сообщения в реальном времени
- ✅ Заглушки текста для медиа (📷 фото, 🎬 видео, 🖼 стикеры и т.д.)
- 🚧 Медиа-контент (просмотр/отправка файлов) — пока не поддерживаются
- 🚧 Группы, каналы, боты — в планах

---

## 📱 Экраны

| Экран | Что делает |
|-------|-----------|
| **Настройка API** | Ввод `api_id` и `api_hash` с [my.telegram.org](https://my.telegram.org) |
| **Вход** | Номер телефона → код из SMS → пароль (2FA) |
| **Чаты** | Список диалогов с последним сообщением |
| **Переписка** | История сообщений + отправка |

Порядок при первом запуске:
```
Настройка API → Вход → Чаты → Переписка
```

---

## 🛠 Сборка

### Android Studio (рекомендуется)

1. Клонируйте репозиторий и откройте проект в Android Studio.
2. Дождитесь синхронизации Gradle.
3. **Run → Run 'app'** на устройстве или эмуляторе.

### Командная строка

```bash
./gradlew assembleDebug
# APK: app/build/outputs/apk/debug/app-debug.apk
```

### GitHub Actions

Каждый push в `main`/`master` автоматически собирает debug APK —
артефакт `moongram-debug-apk` можно скачать из вкладки **Actions**.

> **Требования:** JDK 17, Android SDK (platform 36, build-tools 34.0.0).
> `compileSdk 36` обязателен: AAR TDLib собран против API 36,
> `minSdk 23` — требование того же AAR.
> Локальная сборка возможна и через Android Studio, и через CLI.

---

## 🔑 API-креды Telegram

TDLib не работает без `api_id` и `api_hash`. Их нужно один раз получить на
[my.telegram.org](https://my.telegram.org):

1. **API development tools → Create new application**
2. Скопируйте `api_id` (число) и `api_hash` (32 hex-символа)

**Способ 1 — прямо в приложении (основной):**
при первом запуске Moongram сам откроет экран «Настройка API». Введите оба
значения и нажмите «Сохранить и продолжить». Креды сохраняются в
`SharedPreferences` и переживают перезапуск.

**Способ 2 — при сборке (для CI):**

```bash
cp local.properties.example local.properties
# отредактируйте: TELEGRAM_API_ID=... и TELEGRAM_API_HASH=...
./gradlew assembleDebug
```

Подробности — в [`local.properties.example`](local.properties.example).
Файл `local.properties` в `.gitignore`, поэтому секреты не попадут в репозиторий.

> ⚠️ Не публикуйте свои `api_id` / `api_hash` — это ваш ключ к API Telegram.

---

## 🏗 Архитектура

```
com.moongram.sanke
├── TelegramForkApplication   — создание TDLib Client, авторизация,
│                               загрузка чатов/сообщений, отправка
├── TdConfig                  — api_id / api_hash (SharedPreferences → BuildConfig)
├── ApiSettingsActivity       — ввод API-кредов
├── LoginActivity             —StateMachine: WaitPhoneNumber → WaitCode → WaitPassword → Ready
├── MainActivity              — список чатов (RecyclerView)
├── ChatActivity              — переписка (история + отправка)
├── Chat / Message            — модели
└── ChatListAdapter / MessageAdapter — адаптеры RecyclerView
```

**Ключевые решения:**

- **TDLib через JNI** — библиотека подключена как
  [`com.github.capullo-tech:lib-tdlib-android`](https://github.com/capullo-tech/lib-tdlib-android)
  (JitPack): классы `org.drinkless.tdlib.*` + нативный `libtdjni.so`
  из одной сборки — это обязательно, версии классов и `.so` должны совпадать.
- **Асинхронные обновления** — `Client.ResultHandler` / `authStateListener` /
  `chatListListener` / `newMessageListener` доставляют состояние в UI
  через `runOnUiThread`.
- **ViewBinding** вместо `findViewById`.

---

## 📂 Структура проекта

```
moongram/
├── .github/workflows/android-build.yml   # CI: сборка debug APK
├── app/
│   ├── build.gradle                      # AGP 8.5, API-креды → BuildConfig
│   └── src/main/
│       ├── java/com/moongram/sanke/      # Kotlin-исходники
│       ├── res/layout/                   # экраны и пузыри сообщений
│       ├── res/mipmap-*/                 # иконка (icons.png)
│       └── AndroidManifest.xml
├── gradle/wrapper/                       # Gradle 8.7
├── icons.png                             # исходник иконки
└── local.properties.example              # шаблон кредов
```

---

## 🗺 Планы

- [ ] Медиа: фото, видео, документы, стикеры
- [ ] Группы и каналы
- [ ] Пуши-уведомления (FCM)
- [ ] Голосовые и видеозвонки
- [ ] Секретные чаты
- [ ] Кастомные темы и оформление
- [ ] Встроенные AI-функции

---

## 📄 Лицензия

MIT. Используйте свободно.

> **Оговорка:** Moongram не связан с Telegram FZ-LLC. Название «Telegram»
> упоминается только как указание на протокол и TDLib. Соблюдайте
> [Условия использования Telegram API](https://core.telegram.org/api/terms).
