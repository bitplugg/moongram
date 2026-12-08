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
- ✅ **Группы и каналы**: тип диалога в списке, участники с ролями,
      добавление по `@username`, ссылка-приглашение, создание группы
      с мультивыбором контактов
- ✅ **Боты**: пометка бота в списке чатов (🤖)
- ✅ **Медиа**: отправка фото/видео/аудио/документов из системного пикера,
      скачивание и показ фото в пузыре, полноэкранный просмотр
- ✅ **Голосовые сообщения**: запись с осциллограммой (кнопка 🎤), отправка,
      скачивание и воспроизведение с кнопкой ▶/⏸
- ✅ **Опросы**: вопрос, варианты с процентами и числом голосов
      (голосование — только на сервере: в этой сборке TDLib нет `SendPollAnswer`)
- ✅ **Игры, покупки, геолокация, места, контакты**: человекочитаемый вид
      (название/описание, сумма, координаты, имя и телефон)
- ✅ **Пуши-уведомления (FCM)**: приём данных-пушей, уведомление с переходом
      в чат, регистрация токена у TDLib. Включается своим `google-services.json`
      (см. раздел «Пуш-уведомления»)
- ✅ **Релизы в CI**: тег `v*` → подписанный APK + release notes
- 🚧 Голосовые и видеозвонки
- 🚧 Секретные чаты

---

## 📱 Экраны

| Экран | Что делает |
|-------|-----------|
| **Настройка API** | Ввод `api_id` и `api_hash` с [my.telegram.org](https://my.telegram.org) |
| **Вход** | Номер телефона → код из SMS → пароль (2FA) |
| **Чаты** | Список диалогов: аватар, тип (👥 группа / 📢 канал / 🤖 бот), последнее сообщение; FAB — создание группы |
| **Переписка** | История сообщений, отправка, имена авторов в группах, вложения, голосовые, опросы |
| **Информация о чате** | Тип, число участников, описание, список участников, добавление участника, ссылка-приглашение |
| **Просмотр фото** | Полноэкранное изображение |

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

### 🚀 Релизы

Workflow `release.yml` создаёт GitHub Release автоматически:

```bash
git tag v0.2.0
git push origin v0.2.0
```

- собирается **подписанный** `Moongram-<версия>.apk`;
- release notes генерируются из git-истории с прошлого тега
  (группировка: ✨ возможности / 🐛 исправления / 🔧 техработы / 📋 прочее)
  и дополняются автозаметками GitHub;
- релиз публикуется с APK ассетом.

Подпись: если заданы секреты `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`,
`KEY_ALIAS`, `KEY_PASSWORD` — используется ваш кейстор, иначе CI генерирует
одноразовый самоподписанный (APK всё равно устанавливаемый).
Ручной запуск — **Actions → Release → Run workflow** с именем тега.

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

## 🔔 Пуш-уведомления (FCM)

Пуши работают **не включаются по умолчанию**: в репозитории нет
`google-services.json` (это конфигурация Firebase-проекта, секрет).
Без него приложение собирается и работает как раньше — просто без пушей.

Чтобы включить:

1. Создайте проект в [Firebase Console](https://console.firebase.google.com)
   и добавьте приложение с package name `com.moongram.sanke`.
2. Скачайте `google-services.json` и положите его в `app/`
   (шаблон — [`app/google-services.json.example`](app/google-services.json.example)).
3. Пересоберите проект — плагин `google-services` подключится автоматически
   (в `app/build.gradle` он применяется только при наличии файла).

Что происходит при включении:

- `PushBridge` инициализирует Firebase и запрашивает FCM-токен;
- токен сохраняется в `SharedPreferences` и регистрируется у TDLib
  (`RegisterDevice` → `DeviceTokenFirebaseCloudMessaging`) после входа —
  Telegram начнёт слать пуш-данные, когда приложение свёрнуто;
- `MoongramPushService` ловит пуш и показывает уведомление
  (канал «Сообщения»); тап по уведомлению открывает нужный чат;
- на Android 13+ разрешение на уведомления запрашивается при первом запуске.

Файл `google-services.json` уже в `.gitignore`.

---

## 🏗 Архитектура

```
com.moongram.sanke
├── TelegramForkApplication   — создание TDLib Client, авторизация,
│                               загрузка чатов/сообщений, отправка,
│                               кэши имён/файлов, группы и медиа
├── TdConfig                  — api_id / api_hash (SharedPreferences → BuildConfig)
├── ApiSettingsActivity       — ввод API-кредов
├── LoginActivity             — StateMachine: WaitPhoneNumber → WaitCode → WaitPassword → Ready
├── MainActivity              — список чатов + создание группы (FAB)
├── ChatActivity              — переписка: история, отправка, вложения,
│                               запись голосового (MediaRecorder + осциллограмма)
├── ChatInfoActivity          — участники, описание, инвайт-ссылка
├── PhotoViewActivity         — полноэкранный просмотр фото
├── VoicePlayer               — воспроизведение голосовых (MediaPlayer, один файл)
├── PushBridge / MoongramPushService — FCM: токен → TDLib RegisterDevice, приём пушей
├── Chat / Message / MediaKind      — модели (в т.ч. PollOptionUi для опросов)
├── Contacts (ContactUser, GroupMember, ChatDetails) — данные групп
└── ChatListAdapter / MessageAdapter / GroupMemberAdapter — адаптеры RecyclerView
```

**Ключевые решения:**

- **TDLib через JNI** — библиотека подключена как
  [`com.github.capullo-tech:lib-tdlib-android`](https://github.com/capullo-tech/lib-tdlib-android)
  (JitPack): классы `org.drinkless.tdlib.*` + нативный `libtdjni.so`
  из одной сборки — это обязательно, версии классов и `.so` должны совпадать.
- **Асинхронные обновления** — `Client.ResultHandler` / `authStateListener` /
  `chatListListener` / `newMessageListener` / `fileUpdateListener` доставляют
  состояние в UI через `runOnUiThread`.
- **Кэши в Application** — имена пользователей, заголовки чатов и пути
  скачанных файлов живут в `TelegramForkApplication`, поэтому экраны
  не перезапрашивают одно и то же.
- **Вложения** — для отображения качается превью (thumbnail), а не сам файл;
  полный файл скачивается только по запросу.
- **ViewBinding** вместо `findViewById`.

---

## 📂 Структура проекта

```
moongram/
├── .github/workflows/android-build.yml   # CI: сборка debug APK
├── .github/workflows/release.yml         # CI: релиз по тегу v*
├── app/
│   ├── build.gradle                      # AGP 8.5, API-креды → BuildConfig, подпись релиза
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

- [x] Медиа: фото, видео, документы, аудио (отправка + показ)
- [x] Группы и каналы
- [x] Ссылки-приглашения и добавление участников
- [x] Автоматические релизы с release notes
- [x] Голосовые сообщения: запись и воспроизведение
- [x] Опросы, игры, покупки, геолокация, контакты (отображение)
- [x] Пуши-уведомления (FCM) — включается своим `google-services.json`
- [ ] Голосовые и видеозвонки
- [ ] Секретные чаты
- [ ] Кастомные темы и оформление
- [ ] Система плагинов
- [ ] Встроенные AI-функции

---

## 🙏 Благодарности

- **[TDLib](https://core.telegram.org/tdlib)** — движок протокола Telegram,
  на котором построен клиент.
- **[exteraGram](https://github.com/exteraSquad/exteraGram)** — форк Telegram
  от Extera Squad. Большое спасибо команде Extera за вдохновение, практику
  по работе с Telegram API и идеи, которые помогают развивать Moongram.
- **[capullo-tech/lib-tdlib-android](https://github.com/capullo-tech/lib-tdlib-android)**
  — готовая сборка TDLib для Android, подключённая через JitPack.

---

## 📄 Лицензия

MIT. Используйте свободно.

> **Оговорка:** Moongram не связан с Telegram FZ-LLC. Название «Telegram»
> упоминается только как указание на протокол и TDLib. Соблюдайте
> [Условия использования Telegram API](https://core.telegram.org/api/terms).
