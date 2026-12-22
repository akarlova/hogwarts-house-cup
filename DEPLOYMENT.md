# Развёртывание Hogwarts House Cup — Corporate Edition

Инструкция для IT-службы. Целевая среда предоставлена владельцем. Ubuntu Server 24.04 LTS amd64, 4 vCPU, 8 GB RAM, Docker Engine 29.10.2, Docker Compose 5.8.1, Nginx на хосте. Проверка на корпоративной машине проводится отдельно. Тег исходников и образа `v1.0.0-corporate`. Университетский тег `v1.0.0-university` сохраняется.

## Архитектура и требования

```text
Браузеры → Nginx (80 → 443, TLS) → 127.0.0.1:8083 → app:8080
                                                      │
                                        закрытая сеть database
                                                      │
                                              postgres:5432
```

Java 21, Spring Boot 4.2.0, Spring Security, Spring Session JDBC, Thymeleaf, Flyway V1–V9, PostgreSQL 17.12. springdoc 3.2.1 выключен в prod. Образ собирается через Maven Wrapper внутри Dockerfile и запускается от UID/GID 10001. Java и Maven на сервере отдельно устанавливать не нужно. Для сборки нужны исходники, доступ Docker к базовым образам и доступ Maven к репозиторию зависимостей либо согласованный внутренний mirror. После сборки приложению нужны PostgreSQL и смонтированные файлы. В исходниках табло использует обычный HTTP polling и запросы к ресурсам того же origin. WebSocket, EventSource, внешних runtime API и CDN в сценариях приложения нет. Доступ к PostgreSQL с хоста и из внешних сетей через Compose не публикуется.

## Комплект

- Из Git взять подтверждённый корпоративный снимок. Для сборки нужны `Dockerfile`, `.dockerignore`, `pom.xml`, `mvnw`, `.mvn/wrapper/maven-wrapper.properties` и `src/main/**`. В поставку входят также `compose.yaml`, `compose.corporate.yaml`, `compose.audio.yaml`, `scripts/init-quickstart.sql`, `.env.example`, `deploy/nginx/hogwarts.conf`, `deploy/nginx/hogwarts-proxy.conf` и этот документ.
- Отдельно получить приватный пакет аудио: три музыкальные композиции, девять обработанных эффектов, `SOURCES.txt` и `SHA256SUMS`. Передавать только по согласованному каналу. Владелец подтверждает право корпоративного воспроизведения.
- IT создаёт собственные `.env.corporate`, TLS-сертификаты, ключи, DNS и правила доступа. Базы, резервные копии, журналы и DEV-данные с ноутбука не входят в поставку.

## Получение выпуска

Выполняйте команды из Bash под учётной записью администратора развёртывания с доступом к Docker. Подготовьте каталоги до получения файлов.

```bash
sudo install -d -o "$(id -un)" -g "$(id -gn)" -m 0750 /srv/hogwarts
install -d -m 0700 /srv/hogwarts/incoming /srv/hogwarts/backups
```

**Основной способ — из GitHub.** Используйте опубликованный тег и учётную запись IT с доступом к репозиторию:

```bash
git clone --branch v1.0.0-corporate --single-branch git@github.com:akarlova/hogwarts-house-cup.git /srv/hogwarts/app
cd /srv/hogwarts/app
git describe --tags --exact-match HEAD
```

**Альтернативный способ — из архива.** ZIP служит резервной копией исходников и подходит для установки без доступа к GitHub. Положите полученные файлы поставки в `/srv/hogwarts/incoming`. Сравните контрольные суммы и распакуйте исходники в новый пустой каталог:

```bash
cd /srv/hogwarts/incoming
sha256sum -c SHA256SUMS
mkdir -m 0750 /srv/hogwarts/app
unzip hogwarts-corporate-source.zip -d /srv/hogwarts/app
cd /srv/hogwarts/app
cat RELEASE-CANDIDATE.txt
```

В обоих вариантах приватный аудиоархив передаётся отдельно. После подтверждения прав на воспроизведение распакуйте его и проверьте доступ контейнера к файлам. При установке без звука пропустите распаковку и исключите аудиослой в командах Compose.

```bash
mkdir -m 0750 /srv/hogwarts/private-audio
unzip /srv/hogwarts/incoming/hogwarts-corporate-private-audio.zip -d /srv/hogwarts/private-audio
(cd /srv/hogwarts/private-audio && sha256sum -c SHA256SUMS)
sudo chgrp -R 10001 /srv/hogwarts/private-audio
chmod 0750 /srv/hogwarts/private-audio
find /srv/hogwarts/private-audio -maxdepth 1 -type f -exec chmod 0640 {} +
```

## Подготовка каталогов и переменных

Рекомендуемая структура: исходники `/srv/hogwarts/app`, приватный каталог `/srv/hogwarts/private-audio`, защищённый каталог бэкапов `/srv/hogwarts/backups`. PostgreSQL хранит данные в именованном томе `hogwarts-corporate_postgres-data`. Проверьте наличие места под образ, базу и отдельную копию для восстановления. Для первой установки используйте новый пустой том этого проекта. При повторном запуске и обновлении используйте тот же том и те же пароли. Имя `hogwarts-corporate` закреплено в `compose.corporate.yaml` и явно указано в функции `hc`, поэтому переход из `app` в `app-next` не создаёт другой том. Монтирование аудио — bind mount read-only. Дайте UID 10001 право чтения файлов и прохода по каталогам, без права записи.

```bash
cd /srv/hogwarts/app
umask 077
install -m 600 .env.example .env.corporate
${EDITOR:-nano} .env.corporate
```

В файле `.env.corporate` обязательно замените `POSTGRES_DB` на `postgres` и задайте три начальных секрета из таблицы. Compose читает именно этот файл через `--env-file`. Используйте для первого Headmaster отдельный пароль из менеджера паролей и сохраните его до обязательной смены.

| Переменная | Значение в корпоративной установке |
|---|---|
| `POSTGRES_DB` | `postgres`, служебная начальная база образа |
| `POSTGRES_USER` | `hogwarts_app`, административная роль PostgreSQL для инициализации и обслуживания |
| `POSTGRES_PASSWORD` | Уникальный пароль администратора PostgreSQL |
| `POSTGRES_HOST_PORT` | Локальный DEV-параметр, корпоративный слой сбрасывает публикацию порта |
| `PROD_POSTGRES_PASSWORD` | Отдельный уникальный пароль роли приложения `hogwarts_prod` |
| `HHC_APP_PORT` | `8083` по умолчанию, порт loopback для Nginx |
| `HHC_IMAGE_TAG` | `v1.0.0-corporate` для первого релиза, отдельное значение для каждого следующего образа |
| `HEADMASTER_USERNAME` | Логин единственного Headmaster, по умолчанию `headmaster` |
| `HEADMASTER_PASSWORD` | Одноразовый сильный начальный пароль, обязателен на пустой базе |
| `HHC_AUDIO_DIR` | Абсолютный путь к приватному каталогу на Linux, по умолчанию в примере `/srv/hogwarts/private-audio` |

Compose задаёт `SPRING_PROFILES_ACTIVE=prod`, `PROD_POSTGRES_USER=hogwarts_prod`, `PROD_POSTGRES_JDBC_URL=jdbc:postgresql://postgres:5432/hogwarts_house_cup_prod` и `APP_AUDIO_DIRECTORY=/opt/house-cup/audio` при подключении аудио. Драйвер PostgreSQL и Flyway подключаются непривилегированной ролью-владельцем своей базы. Внутренний параметр `QUICKSTART_DB_PASSWORD` передаётся только инициализатору PostgreSQL из `PROD_POSTGRES_PASSWORD`. Приложение не получает пароль администратора PostgreSQL. Не печатайте `.env.corporate` или полный `docker compose config` и не передавайте вывод `docker inspect` целиком.

## Сборка и первый запуск

Все следующие команды Compose выполняются из корня этого выпуска в одном сеансе Bash.

```bash
hc() {
  docker compose --project-name hogwarts-corporate --env-file .env.corporate -f compose.yaml -f compose.corporate.yaml -f compose.audio.yaml "$@"
}
docker version
docker compose version
hc config -q
hc build app
hc up -d --no-build --wait --wait-timeout 180
hc ps
hc config --volumes
docker volume inspect hogwarts-corporate_postgres-data --format '{{.Name}}'
curl --fail --silent --show-error http://127.0.0.1:8083/actuator/health
```

При запуске без приватного аудиокомплекта исключите `-f compose.audio.yaml` из определения `hc`. Табло сохранит визуальную функциональность. При изменении `HHC_APP_PORT` поставьте тот же порт в Nginx и в локальной проверке health. Базовый Compose, корпоративный слой и аудиослой указываются в этом порядке. Корпоративный слой использует `!reset` для удаления локального DEV-порта PostgreSQL. Compose должен поддерживать этот флаг. `compose.demo.yaml` и `compose.quickstart.yaml` предназначены для локальной демонстрации.

Инициализация PostgreSQL на пустом томе создаёт роль `hogwarts_prod` без прав суперпользователя и базу `hogwarts_house_cup_prod`. Flyway автоматически применяет миграции, включая начальные четыре факультета и язык церемонии. Hibernate валидирует схему. Готовность PostgreSQL проверяется по TCP, готовность приложения — через Actuator. Оба контейнера используют `restart: unless-stopped` и ограничение размера локальных журналов. Старт без начального пароля на пустой базе завершится ошибкой и не создаст Headmaster с паролем по умолчанию.

Контроль до пользовательских операций:

```bash
hc exec -T postgres psql -X -v ON_ERROR_STOP=1 -U hogwarts_app -d hogwarts_house_cup_prod <<'SQL'
SELECT version, success FROM flyway_schema_history ORDER BY installed_rank;
SELECT code FROM houses ORDER BY code;
SELECT role, status, must_change_password, count(*) FROM users GROUP BY 1,2,3;
SELECT count(*) AS competitions FROM competitions;
SELECT count(*) AS point_operations FROM point_transactions;
SQL
```

Ожидается Flyway V1–V9, четыре факультета, один Headmaster с обязательной сменой пароля, ноль соревнований и операций. DEV-учётных записей на новой базе нет.

## Nginx, TLS и доступ

Примеры `deploy/nginx/hogwarts.conf` и `deploy/nginx/hogwarts-proxy.conf` рассчитаны на Nginx на том же хосте. Первый включается в `conf.d`, второй размещается в `/etc/nginx/snippets/hogwarts-proxy.conf`. Замените пути сертификатов и при необходимости порт upstream. IT устанавливает сертификаты для каждого домена. Внутренний CA должен быть доверенным у компьютеров оператора и телевизора. На обоих доменах настройте согласованные ACL, DNS и firewall. В корпоративном DNS создайте запись `hogwarts.tekpower` на внутренний адрес Nginx. Для внешнего домена DNS, NAT и firewall на 80/443 настраивает IT после разрешения на внешний доступ. Порты 8083 и 5432 наружу не открывайте.

Подготовьте выпущенные IT сертификаты и ключи в защищённом каталоге `/srv/hogwarts/tls-input/<домен>/` с именами `fullchain.pem` и `privkey.pem`. Для внешнего имени нужен сертификат, которому доверяют телефоны участников. Если внешний доступ ещё не разрешён, установите сертификат только внутреннего имени и перед проверкой Nginx удалите из установленной конфигурации внешний блок `listen 443 ssl` и внешнее имя из блока 80. Полный файл можно установить повторно после разрешения.

```bash
cd /srv/hogwarts/app
sudo install -d -m 0755 /etc/nginx/snippets /etc/nginx/conf.d
domain=hogwarts.tekpower
sudo install -d -m 0750 "/etc/nginx/tls/$domain"
sudo install -m 0644 "/srv/hogwarts/tls-input/$domain/fullchain.pem" "/etc/nginx/tls/$domain/"
sudo install -m 0600 "/srv/hogwarts/tls-input/$domain/privkey.pem" "/etc/nginx/tls/$domain/"
sudo install -m 0644 deploy/nginx/hogwarts-proxy.conf /etc/nginx/snippets/hogwarts-proxy.conf
sudo install -m 0644 deploy/nginx/hogwarts.conf /etc/nginx/conf.d/hogwarts.conf
sudoedit /etc/nginx/conf.d/hogwarts.conf
```

Для одобренного внешнего домена повторите три команды установки сертификата с `domain=hogwarts.tekpower.com.ua` и оставьте оба server-блока. Если `HHC_APP_PORT` отличается от 8083, измените upstream через `sudoedit /etc/nginx/snippets/hogwarts-proxy.conf`.

HTTP по адресу `http://hogwarts.tekpower` служит для перенаправления на `https://hogwarts.tekpower`. Внешний адрес — `https://hogwarts.tekpower.com.ua`. При HTTP браузер не гарантирует рабочую Secure-сессию, а введённые данные были бы переданы открытым текстом. Используйте HTTPS с самого начала, включая регистрацию, вход и административные операции. Если внутренний TLS ещё не готов, используйте согласованный доверенный HTTPS-домен для входа. Secure-флаг в prod сохраняется.

Прокси заменяет forwarded-заголовки собственными значениями, а Spring Boot обрабатывает их в режиме native. App-порт оставьте доступным только локальному прокси. Прокси скрывает Actuator, Swagger UI и OpenAPI, публичные маршруты, изображения и аудио обслуживаются через приложение. Админка требует сессию и роль. При доступе через оба домена авторизация выполняется отдельно на каждом origin.

```bash
sudo nginx -t
sudo systemctl reload nginx
curl -I http://hogwarts.tekpower/display
curl -I https://hogwarts.tekpower/display
```

На порту 80 ожидайте 308. Через HTTPS проверьте `/display`, `/houses`, `/login`, `/register`, доступность опубликованного результата и отказ для служебных путей. `/admin` для гостя перенаправляет на вход. Анонимный административный API не возвращает защищённые данные. Проверьте `Secure`, `HttpOnly` и `SameSite=Lax` у сессионной cookie. Используйте доверенный TLS при проверках, а не отключение проверки сертификата.

После сборки этого комплекта проверьте favicon через согласованный HTTPS-адрес. Запрос без cookies должен вернуть HTTP 200 и изображение. Затем откройте публичное табло и страницу входа в браузере.

```bash
curl --fail --silent --show-error -o /dev/null -w '%{http_code} %{content_type}\n' https://hogwarts.tekpower/favicon.ico
```

После разрешения на внешний доступ проверьте с телефона через мобильную сеть адрес `https://hogwarts.tekpower.com.ua/display`, затем `/login` и `/register` в рамках согласованных прав. Браузер должен открыть страницу без предупреждения о TLS. Если доступ разрешён только через VPN, повторите проверку с VPN и подтвердите отказ вне него. На HTTPS-адресах можно выполнить проверки без учётных данных:

```bash
origin=https://hogwarts.tekpower
# После разрешения внешнего доступа повторите с origin=https://hogwarts.tekpower.com.ua.
for route in /display /login /register /favicon.ico /admin /api/users /actuator/health /swagger-ui.html /v3/api-docs; do
  curl -sS -o /dev/null -w "%{http_code} $route\n" "$origin$route"
done
curl -sS -o /dev/null -w '%{http_code}\n' -X POST "$origin/register"
```

Ожидаются 200 для первых четырёх GET, 302 для `/admin`, 401 для `/api/users`, 404 для трёх служебных маршрутов и 403 для POST без CSRF. Проверьте атрибуты cookie в DevTools на вкладке Network после входа. Под Professor проверьте отказ в доступе к **Users**, под Headmaster — одобрение и деактивацию. После деактивации ранее открытая сессия Professor должна потерять доступ.

## Headmaster и четыре Professor

1. Откройте https://hogwarts.tekpower/login или согласованный внешний HTTPS-адрес и войдите под начальным Headmaster, смените пароль по обязательной форме, затем повторно войдите. Пароль должен иметь не менее 12 символов и не более 72 байт в UTF-8. Раздавайте пароль только согласованным способом.
2. После подтверждения входа очистите `HEADMASTER_PASSWORD` в `.env.corporate`, затем выполните `hc up -d --no-build --force-recreate --wait app`. Повторный запуск на созданной базе сохраняет учётную запись и не меняет пароль. Изменение `POSTGRES_PASSWORD` или `PROD_POSTGRES_PASSWORD` в файле не меняет пароль существующей роли в БД. Ротацию выполняют отдельно и согласованно.
3. Четыре профессора регистрируются через `/register`. Headmaster сверяет личность и одобряет каждого в **Users**. До одобрения вход с полномочиями недоступен. Деактивация отзывает сессии. Профессора оценивают любой факультет, назначения на испытания организационные.
4. Сессия хранится в PostgreSQL. Изменяющие запросы защищены CSRF. Не включайте DEV-флаги Swagger и небезопасных cookies.

## Аудио и телевизор

В каталоге `/srv/hogwarts/private-audio` проверьте `sha256sum -c SHA256SUMS` перед запуском. Локальная раздача поддерживает byte ranges. Доступ к публичному табло также даёт доступ к разрешённым аудиофайлам, поэтому ограничивайте сеть кругом участников. Контрольные суммы, сведения об источниках и лицензии храните вместе с приватным комплектом. Получите подтверждение прав до мероприятия.

На согласованном HTTPS origin откройте `/display` в актуальном Chrome или Chromium в полноэкранном режиме. Убедитесь, что экран и аудиовыход выбраны правильно и вкладка активна. Нажмите латинскую **A → Enable Sound → Esc**. После обновления страницу нужно активировать заново. Включите оба звуковых флага в настройках нового соревнования до Start. Откройте панель **Display audio** на устройстве Headmaster. Проверьте открывающую композицию, каскады, Stop, Mute и закрывающую композицию. Убедитесь, что табло уже наблюдает активную игру перед Reveal. В форме финализации выберите язык, опубликуйте и проверьте переход к церемонии и третьему треку. Оставьте табло минимум на 153 секунды. Выполните эти проверки на соревновании **Corporate Rehearsal** в PROD.

## Серверная репетиция и переход к мероприятию

1. Разверните PROD на чистой БД проекта `hogwarts-corporate`. Проверьте начального Headmaster и завершите смену его пароля. Зарегистрируйте с реальных устройств четырёх настоящих профессоров и одобрите их под Headmaster.
2. В этом же PROD Headmaster создаёт **Corporate Rehearsal**, добавляет запланированные испытания и включает параметры звука до Start. Подключите реальный телевизор и мобильные устройства по согласованному HTTPS. Откройте `/display` и разблокируйте звук до репетиции.
3. Проведите полный сценарий: начисления, дополнительные испытания, тай-брейкер, Finish Scoring, Reveal, проверка EN/RU при повторной публикации, polling и экран финала. Завершите репетицию публикацией результата. В списке соревнований **Corporate Rehearsal** должно иметь статус **Finished**.
4. В том же интерфейсе создайте новое **Hogwarts House Cup 2026**. Не копируйте начисления и не используйте Reopen у репетиции вместо создания новой игры. Сохраните пользователей, результаты и ревизии репетиции. Предварительно проверьте новый ID и нули в карточке соревнования. Стартуйте его в согласованный момент и повторите проверку нулей до первого начисления.
5. Убедитесь, что `/display` переключился на **Hogwarts House Cup 2026** после Start. Пока новая игра в черновике, табло может показывать последний опубликованный итог репетиции. Это ожидаемо.

Снимок конкретного соревнования проверяется по ID из ссылки карточки в **Competitions**. Подставьте ID новой игры. До Start ожидайте `CREATED`, после Start — `IN_PROGRESS`. До первого начисления все четыре значения в `currentScores` равны 0, а `latestPublishedRevision` и `publishedResult` равны null. Отдельно откройте карточку **Corporate Rehearsal** и проверьте опубликованный результат и историю.

```bash
read -r -p 'ID Hogwarts House Cup 2026: ' competition_id
curl --fail --silent --show-error   "https://hogwarts.tekpower/api/display/state?competitionId=$competition_id"
```

Репетиция и мероприятие используют одни PROD, проект Compose и том. Изолированный проект ниже предназначен только для проверки восстановления резервной копии и предусмотренного аварийного восстановления.

## Backup, Restore и откат

Перед обновлением остановите запись через приложение или объявите окно обслуживания. Защищённый резервный файл ниже включает данные пользователей и хэши паролей. Храните его вне каталога приложения и переносите шифрованным каналом. Административные роли и окружение на новом экземпляре создаются инициализатором с собственными секретами.

```bash
umask 077
backup="/srv/hogwarts/backups/hogwarts-$(date -u +%Y%m%dT%H%M%SZ).dump"
hc exec -T postgres pg_dump -U hogwarts_app -d hogwarts_house_cup_prod -Fc > "$backup"
test -s "$backup"
hc exec -T postgres pg_restore --list < "$backup" > /dev/null
sha256sum "$backup" > "$backup.sha256"
```

Для пробного восстановления используйте новый Compose project с новым томом, отдельным loopback-портом и отдельным env-файлом. Сначала запустите только PostgreSQL, дождитесь health и убедитесь, что база приложения пуста. Затем:

```bash
umask 077
read -r -p 'Absolute backup path: ' backup
test -s "$backup"
install -m 600 .env.example .env.restore
${EDITOR:-nano} .env.restore
```

До запуска заполните `.env.restore` по таблице. Укажите `POSTGRES_DB=postgres`, отдельные DB-пароли, совместимый `HHC_IMAGE_TAG`, существующий аудиокаталог и свободный порт, например `HHC_APP_PORT=8084`. Оставьте `HEADMASTER_PASSWORD` пустым, поскольку учётная запись восстанавливается из дампа.

```bash
restore_hc() {
  docker compose -p hogwarts-restore-check --env-file .env.restore -f compose.yaml -f compose.corporate.yaml -f compose.audio.yaml "$@"
}
restore_hc up -d --wait postgres
sha256sum -c "$backup.sha256"
restore_hc exec -T postgres pg_restore --exit-on-error --single-transaction -U hogwarts_app -d hogwarts_house_cup_prod < "$backup"
restore_hc up -d --no-build --wait app
```

Проверьте Flyway, доступ, счёт, историю и язык ревизий. Не восстанавливайте поверх работающей базы. Для аварийного переключения IT проверяет восстановленный экземпляр и переводит upstream Nginx на его порт. Исходный том сохраняется для диагностики. Используйте только проверенные дампы. См. [PostgreSQL 17 pg_restore](https://www.postgresql.org/docs/17/app-pgrestore.html).

### Обновление и возврат к предыдущему образу

Сделайте и проверьте резервную копию перед обновлением. Остановите запись через приложение на время переключения. Сохраните текущий каталог выпуска, его защищённый env-файл и образ. Для Git получите следующий утверждённый тег в отдельный каталог, для архива распакуйте следующий проверенный комплект в этот каталог. В обоих случаях сохраните имя Compose-проекта `hogwarts-corporate`, чтобы подключить исходный том.

```bash
read -r -p 'Approved next release tag: ' next_tag
# Вариант для опубликованного Git-тега.
git clone --branch "$next_tag" --single-branch git@github.com:akarlova/hogwarts-house-cup.git /srv/hogwarts/app-next
# Для поставки из архива вместо clone распакуйте проверенный архив в пустой app-next.
install -m 600 /srv/hogwarts/app/.env.corporate /srv/hogwarts/app-next/.env.corporate
cd /srv/hogwarts/app-next
${EDITOR:-nano} .env.corporate
hc config -q
hc build app
hc up -d --no-build --wait --wait-timeout 180
hc ps
curl --fail --silent --show-error http://127.0.0.1:8083/actuator/health
```

В редакторе измените `HHC_IMAGE_TAG` на утверждённый новый тег. Оставьте прежние пароли, порт и каталог аудио, если их изменение не согласовано. Проверьте миграции, вход и опубликованный результат без записей в рабочей базе. Проверку новой публикации включите в полную репетицию Corporate Rehearsal. После неё при обновлении проверяйте существующую публикацию без записи.

Для отката, если прежний образ совместим с текущей схемой, вернитесь в предыдущий каталог с его env-файлом и запустите сохранённый образ без пересборки:

```bash
cd /srv/hogwarts/app
hc up -d --no-build --pull never --wait --wait-timeout 180 app
hc ps
curl --fail --silent --show-error http://127.0.0.1:8083/actuator/health
```

При несовместимости восстановите резервную копию до обновления в отдельном томе, запустите совместимый предыдущий образ и переключите upstream после проверки. Согласуйте судьбу операций после backup до переключения.

## Диагностика и остановка

```bash
hc ps
hc logs --tail=100 app postgres
hc restart app
hc stop app postgres
```

Проверяйте upstream, health, права на каталог аудио, фактический профиль, DNS, доверие сертификату и границы доступа. Перед передачей журналов IT проверьте их на наличие персональных данных. `stop` оставляет контейнеры и данные. Не используйте `down -v` и команды очистки томов.

## Локальная проверка поставки

На Docker Desktop проверены образ Linux amd64, чистый PostgreSQL 17.12 с Flyway V1–V9, оба локальных виртуальных хоста Nginx с тестовым TLS, Security и CSRF, регистрация и отзыв сессии Professor, публикации EN/RU, polling, графика и 12 аудиоресурсов с Range. В отдельную тестовую БД восстановлен backup. После рестарта сохранены данные и вход. Некритические замечания: на прежней сборке Chrome получил 404 для favicon. В этом выпуске ICO добавлен, HTTP-проверка после сборки остаётся в серверном чек-листе. Дополнительный браузерный переход к EN был отложен из-за места на C:. При ручной аудиоприёмке малые каскады +1/+4 оказались неслышны владельцу и приняты в текущем виде.

## Серверная приёмка

- [ ] Проверить заявленные версии Docker и Compose, amd64, место на диске, закрытый PostgreSQL, loopback-порт приложения и ACL.
- [ ] Проверить чистую установку, V1–V9, четыре факультета и пустые соревнования, обязательную смену пароля Headmaster. Подтвердить четырёх профессоров.
- [ ] Проверить TLS на обоих доменах, редиректы HTTP, CSRF, роли, cookie, деактивацию и блокировку служебных маршрутов. Внешний доступ включать после разрешения.
- [ ] В PROD провести Corporate Rehearsal на реальном телевизоре и телефонах: scoring, тай-брейкер, публикация и повторная публикация EN/RU, polling, 4K, favicon и звук. Завершить репетицию. В том же PROD создать Hogwarts House Cup 2026, сохранить пользователей и историю и проверить нули до первого начисления.
- [ ] Выполнить рестарт и восстановление тестового backup, подтвердить сохранность данных и согласовать окно обновления и откат.
- [ ] На устройстве мероприятия проверить звук, сеть, полноэкранный режим и удержание кадра. Зафиксировать результаты до переключения трафика.

Справка: [Compose merge и !reset](https://docs.docker.com/reference/compose-file/merge/), [Spring Boot за reverse proxy](https://docs.spring.io/spring-boot/how-to/webserver.html), [Nginx proxy module](https://nginx.org/en/docs/http/ngx_http_proxy_module.html).
