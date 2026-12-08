# SmartRecipes Android (Bridge App) — Specifiche Architetturali e Piano Implementativo

## 1. Problem Statement

Gli utenti del robot da cucina **Monsieur Cuisine Smart (MC3.0)** dispongono dei repository open source [gerkensm/smart-recipe](https://github.com/gerkensm/smart-recipe) e del relativo fork [alexeibespalov/smart-recipe-for-claude](https://github.com/alexeibespalov/smart-recipe-for-claude) (licenza MIT), che automatizzano la creazione e pubblicazione di ricette sull'account personale `monsieur-cuisine.com`. Entrambe le soluzioni sono però pensate per ambienti desktop (CLI Node.js o server MCP per Claude Desktop) e dipendono da Chromium/Playwright per gestire l'accesso SSO My Lidl.

Su smartphone Android, quando la ricetta viene creata o adattata in una sessione di chat AI esterna (es. app Gemini), non esiste un percorso nativo per validare i vincoli hardware dell'MC3.0 e caricare la ricetta sull'account personale senza ricorrere a un PC, a server intermediari di terze parti o a chiavi API LLM nell'app.

Questo documento specifica **SmartRecipes Android**, un'applicazione Android nativa in Kotlin che opera come bridge locale tra la chat AI esterna e il portale `monsieur-cuisine.com`, utilizzando [alexeibespalov/smart-recipe-for-claude](https://github.com/alexeibespalov/smart-recipe-for-claude) al commit `534ad61bfc1779c13ed989b10e9e96c8d5fa64aa` come unica fonte autoritativa di protocollo, cataloghi e regole di validazione. Il repository upstream originario (`gerkensm/smart-recipe`) non è intercambiabile perché privo di pubblicazione privata (`setRecipeStatus`), modalità `heatWater`, controllo `speed >= 1`, limite alte velocità `fastSpeed`, retry `40008` e fix sui gruppi ingredienti.

---

## 2. Goals & Non-Goals

### 2.1 Goals

- Permettere l'autenticazione all'account My Lidl / `monsieur-cuisine.com` direttamente su Android tramite `WebView` dedicata, con fallback manuale per l'inserimento del cookie di sessione in caso di blocco WAF/Identity Provider.
- Generare offline un Prompt Brief parametrizzato su lingua e accessori posseduti, copiabile in un tap per guidare la generazione JSON nella chat Gemini.
- Acquisire il JSON della ricetta tramite Appunti o Android Share Intent (`ACTION_SEND`, `text/plain`), estrarlo da testo misto o fence Markdown e decodificarlo con validazione restrittiva dei campi.
- Bloccare prima dell'invio qualsiasi ricetta che violi i vincoli hardware deterministici del Monsieur Cuisine Smart (`MC3.0`) e generare un report di errore copiabile per la correzione in chat.
- Inviare la ricetta all'account `monsieur-cuisine.com` come bozza (`draft`) o pubblicazione privata (`private-publish`, visibile sul touchscreen dell'MC3.0 dopo la sincronizzazione dell'account), preservando la ricetta pendente in caso di scadenza sessione o terminazione del processo Android.
- In fase post-MVP (M3): consentire il caricamento di una foto di copertina (prima della creazione della bozza) e la consultazione/spostamento nel cestino (`status: "trash"`) delle ricette personali sull'account.

### 2.2 Non-Goals

- **Pubblicazione pubblica community vietata:** l'app imposta sempre `allowSocialSharing = false` e non invoca mai la pubblicazione pubblica verso la community Lidl (solo `draft` e `private-publish`).
- **Dispositivi diversi da MC3.0:** il protocollo upstream indirizza esclusivamente `deviceTypeIds: [13]` (Monsieur Cuisine Smart MC3.0). Monsieur Cuisine Connect (MC2.0), modelli precedenti e Thermomix/Cookidoo sono fuori scope.
- **Nessuna chiamata LLM in-app e nessun backend intermedio di terze parti:** elaborazione JSON, validazione e storage cifrato avvengono sul dispositivo; la rete comunica solo con `www.monsieur-cuisine.com`, `accounts.lidl.com`, gli URL pre-firmati di upload media e il CDN immagini `mc-web-user-content-cdn.tecpal.com`.
- **Funzionalità escluse dall'MVP:** importazione file `.json` via SAF, `ACTION_SEND` `EXTRA_STREAM`, editor JSON raw su schermo mobile, storico locale invii (Room), scraping di URL web, generazione immagini AI, editor visuale di ricette esistenti, multi-account e pannelli di diagnostica dedicati.
- **Localizzazione UI:** l'interfaccia utente è esclusivamente in italiano; i 6 `SupportedLocale` (`it-IT`, `en-US`, `de-DE`, `fr-FR`, `pl-PL`, `cs-CZ`) si applicano solo a cataloghi statici, payload ricetta e header API.

---

## 3. Proposed Architecture

L'app adotta un'architettura a **2 layer** (`ui` -> `core`) assemblata tramite **Manual Dependency Injection (`AppContainer`)** inizializzato in `SmartRecipesApp`.

```text
[Chat Gemini]
   │  ▲
   │  └── "Copia prompt per Gemini" / "Copia errori per Gemini"
   ▼
[ui: HomeScreen / MainActivity (Clipboard, ACTION_SEND text/plain)]
   │
   ▼
[core/recipe: JsonSanitizer -> RecipeInputParser (strict) -> Mc3HardwareValidator]
   │                                                            │ (errori)
   ▼ (valido)                                                   └──> RecipePreviewScreen
[ui: RecipePreviewScreen] <──> [core/storage: PendingRecipeCache (cacheDir)]
   │
   ├── (sessione assente/scaduta) ──> [ui: AuthScreen (WebView SSO) / Fallback Dialog]
   │                                        │
   │                                        ▼
   │                                  [core/auth: SecureCookieStore (AndroidKeyStore AES-GCM)]
   ▼
[core/recipe: MonsieurCuisineMapper (RecipeInput -> SmartRecipePayload + McCatalogs)]
   │
   ▼
[core/mc: McProxyClient (OkHttp -> POST /proxy-api)] ──> www.monsieur-cuisine.com
[core/mc: PresignedMediaClient (OkHttp no-cookie -> PUT, M3)] ──> URL pre-firmato esterno
```

### 3.1 Host Esterni e Policy Credenziali

| Host | Scopo | Invio Cookie MC | Invio Header Proxy MC |
| --- | --- | --- | --- |
| `https://www.monsieur-cuisine.com` | Gateway `/proxy-api` e avvio/callback SSO `/{lang}/sso/login` | Sì (solo qui) | Sì (su `/proxy-api`) |
| `https://accounts.lidl.com` | Login OIDC My Lidl in `WebView` | No (gestito solo durante la sessione WebView, poi svuotato) | No |
| URL pre-firmato restituito da `api/v1/media/image/upload-url` | Upload binario `HTTP PUT` immagine copertina (M3) | **Mai** | **Mai** |
| `https://mc-web-user-content-cdn.tecpal.com` | Anteprima remota miniature ricette in `AccountRecipesScreen` (M3) | **Mai** | **Mai** |

### 3.2 Protocollo Monsieur Cuisine Smart (MC3.0)

Tutte le operazioni autenticate verso `monsieur-cuisine.com` passano da un singolo endpoint RPC:

- **URL:** `POST https://www.monsieur-cuisine.com/proxy-api`
- **Body JSON:** `{ "endpoint": "<path>", "method": "GET|POST|PATCH", "lang": "<SupportedLocale>", "payload": <opzionale> }`
- **Header obbligatori:** `Content-Type: application/json`, `User-Agent: Mozilla/5.0`, `X-Request-ID: <UUID>`, `x-bypass-cdn: cd844315-77c4-46ba-83fe-7702d13b12b2` (header pubblico del frontend web), `device-type: web`, `Accept-Language: <locale>`, `Referer: <createRecipeUrl(locale) o recipeUrl(id, locale)>`, `Cookie: <cookieSessione>`. Non sono usati `X-CSRF-Token` né `Origin`.

Operazioni effettive del backend (non esiste alcun endpoint remoto `list_recipe_creation_options` né alcun `HTTP DELETE`):

| Operazione client | `endpoint` nel proxy | `method` | Note protocollari |
| --- | --- | --- | --- |
| `getCurrentUser()` | `api/v1/users` | `GET` | Verifica validità sessione; garantisce solo `id` opzionale. |
| `listDrafts(page, size, status)` | `api/v3/auth/user/recipes?size=...&page=...&filters[status][]=draft&filters[status][]=private-publish` | `GET` | Elenco bozze e ricette private (M3 e smoke test M0 con `size=1`). |
| `requestImageUploadUrl()` | `api/v1/media/image/upload-url` | `POST` | Chiamato 2 volte (`<uuid>_details.jpg` e `<uuid>_thumbnail.jpg`) **prima** di `createRecipe` (M3). |
| `uploadMediaBytes()` | URL pre-firmato esterno | `PUT` | Chiamata diretta via `PresignedMediaClient` (senza `/proxy-api`, senza cookie), `Content-Type: image/jpeg`. |
| `waitForMedia()` | `api/v1/media?ids[]=<id1>&ids[]=<id2>` | `GET` | Polling fino a 30 tentativi x 1000 ms finché ogni elemento ha `id` e `url`; su timeout procede con i `mediaId` ottenuti (M3). |
| `createRecipe(payload)` | `api/v3/auth/user/recipes/` | `POST` | Salva sempre inizialmente come `draft`. Se risponde `code == 40008` con `categoryIds` non vuoto, ritenta automaticamente con `categoryIds = []`. |
| `setRecipeStatus(id, status)` | `api/v3/auth/user/recipes/{id}` | `PATCH` | Payload `{ "status": "private-publish" \| "draft" \| "trash" }`. Su `private-publish` il server verifica nomi gruppo ingredienti non vuoti (altrimenti `code == 40004`). |

**Rilevamento errori e scadenza sessione:**

- La risposta di `/proxy-api` viene validata strutturalmente (`assertVendorResponse`) per rilevare modifiche impreviste di schema lato server.
- Anche con **HTTP 200 OK**, un body JSON con `code != 0` rappresenta un errore applicativo.
- **Sessione scaduta (`SessionExpired`):** HTTP `401`, oppure HTTP `200` con `code == 110002` o `message == "ExpiredAuthCookieException"`, oppure risposta HTML/redirect verso login.
- **Blocco WAF o breaking change (`ApiBlockedOrChanged`):** HTTP `403` o fallimento di `assertVendorResponse`. Non riapre automaticamente `AuthScreen` (evita loop infiniti in caso di blocco WAF o rotazione del token statico `x-bypass-cdn`), ma mostra un errore esplicito all'utente.
- I cataloghi `complexityIds`, `categoryIds` (23 ID), `defaultIngredientGroupName` e `createRecipeUrl` sono statici e inclusi nell'app in `McCatalogs` (estratti da `src/catalogs/catalogs.ts`, `src/locales/locales.ts`, `src/mc/urls.ts`). Tutte le costanti volatili (`BASE_URL`, `PROXY_BYPASS_TOKEN`, `DEVICE_TYPE_ID = 13`) sono isolate in `McProtocolConfig`.

### 3.3 Modello Dati Dual-Schema (`RecipeInput` -> `SmartRecipePayload`)

L'app utilizza **due soli modelli** allineati alla Dual-Schema Architecture upstream (`src/recipes/schema.ts`), eliminando il modello intermedio `BridgeRecipe` e i campi inesistenti nel backend (`measuringCup`, `order` manuale negli step, associazione strutturata ingrediente-step):

1. **`RecipeInput` (input JSON da Gemini):** struttura discriminata per tutti i **19 programmi** (`none` + 18 Smart Modes di `SMART_MODE_TYPES`, inclusa `heatWater`). Decodificato con **`ignoreUnknownKeys = false`** affinché chiavi allucinate dall'LLM generino errore esplicito invece di essere scartate silenziosamente. Il normalizzatore d'ingresso ammette due sole tolleranze ergonomiche rispetto allo schema upstream rigido:
   - `settings.complexity` accetta sia l'intero `complexityId` upstream (es. `109`) sia gli alias testuali `"easy" | "medium" | "hard"`, risolti tramite `McCatalogs` per il `locale` attivo;
   - `categoryIds` e `nutrients` assumono default `[]` se omessi.
2. **`SmartRecipePayload` (payload API Lidl):** costruito deterministicamente da `MonsieurCuisineMapper` (garantito dal type system Kotlin e verificato da unit test sulle fixture upstream, senza seconda validazione JSON Schema a runtime). Le risposte JSON provenienti dal backend vendor vengono invece decodificate con `ignoreUnknownKeys = true`.

Vincolo critico del display MC3.0 su ogni passaggio: `title` (obbligatorio, 1–80 caratteri) e `description` (0–240 caratteri, consentita **solo** per `none`, `scale` e `turbo`; obbligatoriamente `""` per tutte le altre 16 modalità automatiche).

Esempio minimo conforme a `RecipeInput`:

```json
{
  "schemaVersion": 1,
  "title": "Risotto allo zafferano (Carnaroli)",
  "description": "Risotto allo zafferano senza vino per 2 persone.",
  "settings": {
    "locale": "it-IT",
    "complexity": "easy"
  },
  "categoryIds": [260, 473],
  "nutrients": [
    { "name": "calories", "unit": "kCal", "amount": 480 },
    { "name": "carbohydrate", "unit": "g", "amount": 78 },
    { "name": "fat", "unit": "g", "amount": 12 },
    { "name": "protein", "unit": "g", "amount": 11 }
  ],
  "servingSize": {
    "amount": 2,
    "unit": "porzioni",
    "instruction": "Tritare la cipolla, rosolare con olio, tostare il riso e cuocere con brodo e zafferano.",
    "preparationTime": 5,
    "readyInTime": 25,
    "ingredientGroups": [
      {
        "name": "Base",
        "ingredients": [
          { "name": "Cipolla bionda", "amount": "40", "unit": "g", "isOptional": false },
          { "name": "Riso Carnaroli", "amount": "200", "unit": "g", "isOptional": false }
        ]
      }
    ],
    "steps": [
      {
        "title": "Inserire la cipolla",
        "description": "Inserire 40 g di cipolla a pezzi nel boccale e chiudere con il misurino.",
        "mode": { "type": "none" }
      },
      {
        "title": "Tritare la cipolla",
        "description": "",
        "mode": {
          "type": "manualCooking",
          "temperature": 0,
          "minutes": 0,
          "seconds": 5,
          "speed": 5,
          "rotationDirection": "right"
        }
      }
    ]
  }
}
```

### 3.4 Validatore Vincoli Hardware MC3.0 (`Mc3HardwareValidator`)

`Mc3HardwareValidator` è un modulo Kotlin puro che applica **esclusivamente vincoli deterministici** allineati 1:1 a `src/recipes/constants.ts`, `src/recipes/modes.ts`, `src/recipes/schema.ts` e `src/pipeline/recipe-checks.ts`:

- Tutte le violazioni dei parametri di macchina, dei limiti di lunghezza/cardinalità e del toggle accessorio `foodProcessor` producono errori bloccanti (`Severity.ERROR`) che disabilitano l'invio.
- I vincoli culinari cumulativi non modellati strutturalmente nello schema API (carico massimo 500 g in `roast`, capacità utile boccale 3 L, acqua minima 500 ml per `steam`, cooldown 30 minuti tra due impasti, limite 1,5 L per `heatWater`) **non** vengono valutati con euristiche NLP su testo libero, ma sono forniti esplicitamente nel Prompt Brief per Gemini (Appendice A).

### 3.5 Autenticazione, Sicurezza e Persistenza

- **Flusso SSO OIDC:** `AuthScreen` apre direttamente `https://www.monsieur-cuisine.com/{lang}/sso/login?redirect_uri={encoded createRecipeUrl(lang)}`. La WebView segue nativamente i redirect verso `accounts.lidl.com` e il ritorno su `www.monsieur-cuisine.com` gestendo `PHPSESSID` e cookie cross-site.
- **Acquisizione e isolamento cookie:** al rientro su `www.monsieur-cuisine.com`, l'app verifica la presenza congiunta dei cookie `wordpress_logged_in_*` e `lidl_sso_id_token` (sintetizzando `wp-wpml_current_language={lang}` se mancante), convalida la sessione tramite `getCurrentUser()`, salva il cookie cifrato in `SecureCookieStore` e **svuota immediatamente `CookieManager`, `WebStorage` e cache della WebView** per non lasciare credenziali in chiaro in `app_webview/Default/Cookies`.
- **Cifratura cookie:** `AndroidKeyStore` nativo (`AES/GCM/NoPadding`, chiave 256-bit) su un singolo file binario in `context.noBackupFilesDir`. In caso di `GeneralSecurityException` o file corrotto, lo store esegue il wipe controllato del file e imposta lo stato `Non connesso` senza crash loop.
- **Preferenze utente:** le 3 preferenze non segrete (`defaultLocale`, `hasFoodProcessor`, `defaultPublishMode`) sono salvate in `DataStore<Preferences>`.
- **Resistenza a Process Death e Retry Idempotente:** la ricetta pendente e lo stato di invio (`{ rawJson, selectedImageUri?, createdDraftId? }`) sono salvati in un singolo file JSON temporaneo in `context.cacheDir`, cancellato al termine dell'invio riuscito o su nuova importazione. Se il processo Android termina durante il re-login WebView o durante il passaggio a un password manager/app OTP, la ricetta e l'eventuale `createdDraftId` vengono ripristinati al rientro, consentendo il retry del solo `PATCH setRecipeStatus(id, "private-publish")` senza duplicare bozze.

---

## 4. User Flows & Screens

### 4.1 `HomeScreen` (MVP)

- **Barra stato connessione:** mostra `Connesso (<label>)` (usando `username`/`email` da `api/v1/users` se presenti, altrimenti fallback `Connesso (ID #<id>)` o `Connesso`), `Sessione scaduta` oppure `Non connesso`, con azione rapida per aprire `AuthScreen`.
- **Azione Prompt Gemini (1 tap):** pulsante `Copia prompt per Gemini` che copia negli appunti il Prompt Brief generato da `PromptBriefGenerator` in base a `defaultLocale` e `hasFoodProcessor`.
- **Canali di acquisizione JSON (2 in MVP):**
  1. **Incolla dagli Appunti (1 tap):** legge la clipboard su azione esplicita dell'utente (rispettando il vincolo Android 10+/13+ sul window focus) e avvia estrazione, parsing e validazione.
  2. **Android Share Intent (`ACTION_SEND`, `text/plain`):** riceve il testo condiviso dalla chat Gemini e apre `RecipePreviewScreen`. Se una ricetta è già aperta, chiede conferma prima di sovrascriverla.
- **Gestione errori ingresso:** se `JsonSanitizer` o il parser falliscono (JSON malformato, chiavi sconosciute, campi obbligatori mancanti, `schemaVersion` non supportata, input > 512 KB), mostra un messaggio puntuale con dettaglio del campo/motivo senza navigare in anteprima.

### 4.2 `AuthScreen` (MVP)

- Visualizza una `WebView` dedicata sul flusso SSO `monsieur-cuisine.com` -> `accounts.lidl.com` con allowlist HTTPS rigorosa e gestione fail-closed degli errori SSL.
- Al rilevamento dei cookie validi e risposta positiva di `getCurrentUser()`, svuota la WebView, salva il cookie cifrato e ritorna alla schermata chiamante (`HomeScreen` o `RecipePreviewScreen`).
- In caso di errore di rete, blocco WAF o impossibilità di completare il login in WebView, espone l'azione per aprire il dialog di inserimento manuale del cookie di sessione.

### 4.3 `RecipePreviewScreen` (MVP)

- **Header:** titolo, porzioni (`amount` + `unit`), tempi (`preparazione / totale` da `preparationTime` / `readyInTime`), locale risolto, complessità, categorie e valori nutrizionali (se presenti).
- **Foto copertina (aggiunta in M3):** selettore immagine tramite Photo Picker nativo Android con anteprima locale del `Bitmap` ridimensionato.
- **Box Validazione Hardware:**
  - Se presenti errori bloccanti (`Severity.ERROR`): disabilita il pulsante di invio, elenca ogni errore con numero step, `fieldPath` e regola violata, ed espone il pulsante **`Copia errori per Gemini`** (disponibile già nell'MVP).
- **Lista Ingredienti:** raggruppata per `ingredientGroups` con nome gruppo, quantità, unità e marcatura `(opzionale)` per `isOptional == true`.
- **Lista Passaggi:** numerazione progressiva, `title`, `description` (solo per `none`, `scale`, `turbo`) e chip visivi per modalità, durata, temperatura, velocità, direzione rotazione o parametri specifici (`grams`, `size`/`texture`, `duration`).
- **Destinazione invio:** scelta radio inizializzata da `defaultPublishMode`:
  - Pubblica in privato (`private-publish`, visibile sul robot dopo la sincronizzazione dell'account).
  - Salva solo come bozza web (`draft`).
- **Pulsante `Invia a Monsieur Cuisine Smart`:** protetto da lock durante l'invio, mostra un progress indicator per fase:
  - In MVP (M2): `Creazione bozza -> Pubblicazione privata` (se selezionata).
  - In M3 con foto selezionata: `Caricamento immagine -> Creazione bozza -> Pubblicazione privata`.
- **Recovery errori invio:**
  - Su `SessionExpired` (`401`, `code == 110002`, `ExpiredAuthCookieException`, redirect HTML): mantiene la ricetta in `PendingRecipeCache`, notifica la scadenza, apre `AuthScreen` e al rientro ripristina `RecipePreviewScreen` pronto al retry.
  - Su fallimento di `PATCH private-publish` dopo creazione bozza riuscita: mostra `Bozza creata (ID <id>), pubblicazione privata non riuscita` con pulsante `Riprova pubblicazione privata` che riesegue solo il `PATCH`.
  - Su errore di rete generico (offline, timeout, 5xx) o `ApiBlockedOrChanged` (`403` / schema mutato): mostra messaggio diagnostico con codice HTTP / `proxyBody.code` e consente retry manuale.

### 4.4 `SettingsScreen` (MVP)

- **Lingua predefinita ricette:** selettore sui 6 `SupportedLocale` (`it-IT` default, `en-US`, `de-DE`, `fr-FR`, `pl-PL`, `cs-CZ`). Precedenza: se `RecipeInput.settings.locale` è presente e supportato, prevale sul default; altrimenti si applica `defaultLocale`. Il locale risolto governa congiuntamente `languageLocale`, `complexityId`, `defaultIngredientGroupName`, `lang` del proxy e `Referer`.
- **Accessorio affettaverdure (`foodProcessor`):** toggle booleano (default `false`); se `false`, `Mc3HardwareValidator` blocca gli step `foodProcessor` e `PromptBriefGenerator` esclude la modalità dal prompt.
- **Modalità pubblicazione predefinita:** selettore `Privata` (default) vs `Bozza`.
- **Sessione account:** stato connessione, pulsante `Test connessione` (`getCurrentUser()`), `Inserisci cookie manualmente` (`AlertDialog` validato via `getCurrentUser()`, con `clearPrimaryClip()` best-effort e avviso sicurezza), pulsante `Logout` (cancella `SecureCookieStore` e svuota `CookieManager`).
- **Info & Licenze Open Source:** disclaimer e testo integrale delle licenze MIT upstream (Appendice B).

### 4.5 `AccountRecipesScreen` (Post-MVP — Milestone 3)

- Elenca le ricette personali sull'account tramite `listDrafts(page = 1, size = 50, status = "all")` con badge di stato (`Sul robot` per `private-publish`, `Bozza` per `draft`) e pulsante `Carica altri` se `page < totalPage`.
- Consente di spostare una bozza o ricetta privata nel cestino tramite `setRecipeStatus(id, "trash")` (`PATCH`), sempre previa conferma in `AlertDialog` esplicito.

---

## 5. Alternatives Considered

| Decisione | Opzione scelta | Alternative valutate e motivo dello scarto |
| --- | --- | --- |
| Architettura integrazione LLM | Bridge locale Android (input JSON da chat Gemini esterna) | (1) **App Android con SDK/API LLM (BYOK):** introduce costi API, gestione chiavi utente e perdita della UX conversazionale di Gemini. (2) **Server proxy / MCP self-hosted:** richiede infrastruttura sempre accesa ed espone cookie di sessione Lidl fuori dal dispositivo. |
| Autenticazione My Lidl | `WebView` integrata + fallback `AlertDialog` cookie manuale | **Chrome Custom Tabs / browser esterno:** isola il cookie jar impedendo all'app di leggere `wordpress_logged_in_*` e `lidl_sso_id_token`. La WebView consente estrazione diretta e wipe immediato; il fallback manuale mitiga eventuali blocchi WAF. |
| Contratto dati JSON | Dual-Schema upstream (`RecipeInput` -> `SmartRecipePayload`) con 2 tolleranze in ingresso | **DTO piatto custom (`BridgeRecipeDto` + `BridgeRecipe`):** introduce un terzo layer di modelli e non può rappresentare i 19 modi polimorfici né la separazione `title`/`description` imposta da MC3.0. |
| Client HTTP | OkHttp 4.x diretto (`McProxyClient` + `PresignedMediaClient`) | **Retrofit + `SessionCookieJar`:** tutte le API MC usano un unico endpoint `POST /proxy-api` con busta dinamica; Retrofit aggiunge boilerplate senza benefici, e un `CookieJar` globale rischierebbe di inviare cookie MC agli URL pre-firmati di upload media. |
| Cifratura cookie | `AndroidKeyStore` AES-256-GCM nativo su `noBackupFilesDir` | (1) **`EncryptedSharedPreferences`:** deprecata in `androidx.security:security-crypto` e soggetta a corruzioni dopo backup/ripristino. (2) **Google Tink + DataStore cifrato:** dipendenza pesante con regole R8 e gestione keyset sovradimensionate per cifrare una singola stringa cookie (le 3 preferenze non sono segreti e restano in `DataStore<Preferences>`). |
| Persistenza ricetta pendente | Singolo file JSON temporaneo in `cacheDir` | (1) **Solo RAM (`ViewModel`):** perso su Android *process death* durante 2FA/password manager. (2) **`SavedStateHandle`:** vincolato al limite `Bundle`/IPC (~500 KB). (3) **Room + checkpoint multi-stato con TTL:** sovrastruttura non giustificata per un singolo invio attivo. |

---

## 6. Risks & Mitigations

| Rischio | Impatto | Mitigazione concreta |
| --- | --- | --- |
| **Variazioni delle API non ufficiali `monsieur-cuisine.com` o rotazione `x-bypass-cdn`** | Fallimento creazione/pubblicazione o errore `403` | Costanti e cataloghi isolati in `McProtocolConfig` e `McCatalogs`; validazione strutturale `assertVendorResponse` su ogni risposta; `403` e cambi di schema mappati a `ApiBlockedOrChanged` (nessun loop di login); retry automatico `code == 40008` senza categorie. |
| **Blocco WAF / anti-bot / Passkey di `accounts.lidl.com` su Android WebView** | Impossibilità di effettuare login via WebView | Verifica anticipata in **Milestone 0 (Auth Spike)** su dispositivo fisico; fallback `AlertDialog` per inserimento manuale del cookie di sessione (validato via `getCurrentUser()`). |
| **Esposizione cookie di sessione (WebView SQLite, backup Android, presigned URL, log)** | Compromissione account My Lidl | Wipe immediato di `CookieManager`/`WebStorage`/cache subito dopo l'estrazione cifrata; `noBackupFilesDir` + `allowBackup="false"` + `dataExtractionRules`; `PresignedMediaClient` separato senza cookie/header MC; redazione di `Cookie`/`Set-Cookie` nei log debug; TLS-only via `network_security_config`. |
| **Android *process death* durante re-login o passaggio a password manager / app 2FA** | Perdita del JSON importato o duplicazione bozze | Salvataggio sincrono su file temporaneo `cacheDir` (`PendingRecipeCache`) prima di aprire `AuthScreen` e prima di ogni chiamata mutante; lock CTA e retry mirato sul solo `PATCH` quando `createdDraftId != null`. |
| **Corruzione chiavi `AndroidKeyStore` (cambio lockscreen, ripristino SO)** | Crash loop all'avvio | Cattura di `GeneralSecurityException` in `SecureCookieStore`: cancellazione del file cifrato/alias chiave, stato `Non connesso` e richiesta nuovo login. |
| **Allucinazioni o JSON malformato da Gemini in chat** | Invio parametri errati o crash parsing | `PromptBriefGenerator` in-app con schema e vincoli reali; `JsonSanitizer` string-aware con cap 512 KB off-main-thread; decodifica `ignoreUnknownKeys = false`; `Mc3HardwareValidator` bloccante + pulsante `Copia errori per Gemini`. |
| **OOM, rotazione 90°, leak GPS/EXIF o timeout `waitForMedia` su foto (M3)** | Crash memoria, foto ruotate o invio metadati GPS | Downsampling `inJustDecodeBounds`/`inSampleSize`, rotazione via `ExifInterface`, ricodifica in `image/jpeg` (rimuove automaticamente EXIF/GPS, max 1600 px, qualità 85%, <= 2 MB), timeout `waitForMedia` 30x1s con prosecuzione tramite `mediaId` ottenuti. |

---

## Detailed Implementation Plan

### 7. Toolchain, Dipendenze e Configurazione Build

Tutte le versioni e impostazioni sono fissate in `gradle/libs.versions.toml` e nei file Gradle (nessuna scelta demandata all'implementatore):

- **Gradle Wrapper:** `8.11.1`
- **JDK Target / `jvmToolchain`:** `17`
- **Android Gradle Plugin (AGP):** `8.7.3`
- **Kotlin & Plugin:** `2.1.0`, con `org.jetbrains.kotlin.plugin.compose` (`2.1.0`) e `org.jetbrains.kotlin.plugin.serialization` (`2.1.0`)
- **SDK:** `compileSdk = 35`, `targetSdk = 35`, `minSdk = 26`
- **Identificatori app:** `namespace = "com.local.smartrecipesbridge"`, `applicationId = "com.local.smartrecipesbridge"`
- **Dipendenze runtime MVP (M0–M2):**
  - `androidx.compose:compose-bom:2025.01.01` (`ui`, `ui-tooling-preview`, `material3`, `material-icons-extended`)
  - `androidx.activity:activity-compose:1.9.3`
  - `androidx.lifecycle:lifecycle-runtime-compose:2.8.7`, `androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7`
  - `androidx.navigation:navigation-compose:2.8.5`
  - `com.squareup.okhttp3:okhttp:4.12.0` e `com.squareup.okhttp3:logging-interceptor:4.12.0` (solo `debugImplementation` con redazione `Cookie`/`Set-Cookie`)
  - `org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3`
  - `androidx.datastore:datastore-preferences:1.1.2`
- **Dipendenze aggiuntive Post-MVP (M3):**
  - `androidx.exifinterface:exifinterface:1.3.7`
  - `io.coil-kt:coil-compose:2.7.0` (solo per miniature remote in `AccountRecipesScreen`; la foto locale in `RecipePreviewScreen` usa il `Bitmap` già decodificato)
- **Dipendenze test:**
  - `junit:junit:4.13.2`
  - `org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0`
  - `com.squareup.okhttp3:mockwebserver:4.12.0`
- **Dependency Injection:** Manual DI tramite `AppContainer` istanziato in `SmartRecipesApp : Application()`. Nessun framework DI (Hilt/Koin esclusi).
- **Android Manifest & Sicurezza:**
  - Permessi: `<uses-permission android:name="android.permission.INTERNET" />`
  - `<application android:name=".SmartRecipesApp" android:allowBackup="false" android:dataExtractionRules="@xml/data_extraction_rules" android:fullBackupContent="@xml/backup_rules" android:networkSecurityConfig="@xml/network_security_config" ...>`
  - `network_security_config.xml`: `<base-config cleartextTrafficPermitted="false" />`
  - `MainActivity`: `android:launchMode="singleTop"`, `android:windowSoftInputMode="adjustResize"`, `intent-filter` per `android.intent.action.SEND` con `mimeType="text/plain"`.
  - **Android 15 Edge-to-Edge (`targetSdk = 35`):** `enableEdgeToEdge()` in `MainActivity.onCreate()`, `Scaffold` con gestione `WindowInsets` e `Modifier.imePadding()` obbligatorio in `AuthScreen` affinché la tastiera non copra i campi login nella WebView.
  - **Tema Compose (`Theme.kt`):** tema chiaro/scuro basato su `isSystemInDarkTheme()`; Dynamic Color abilitato solo per `Build.VERSION.SDK_INT >= Build.VERSION_CODES.S` (API 31+), con palette Material 3 statica di fallback per API 26–30.
- **Build Release & Signing (M3):**
  - `isMinifyEnabled = true`, `isShrinkResources = true`, `proguard-rules.pro` con regole esplicite per `kotlinx.serialization` e classi DTO `@Serializable` + OkHttp.
  - Credenziali keystore lette da `keystore.properties` (escluso da `.gitignore`) o variabili d'ambiente (`MC_KEYSTORE_PATH`, `MC_KEYSTORE_PASSWORD`, `MC_KEY_ALIAS`, `MC_KEY_PASSWORD`); nessuna credenziale nel codice sorgente.

---

### 8. Target Scope & File Boundary

Il workspace `SmartRecipesAndroid` contiene attualmente solo questo file di specifiche. Tutti i file elencati sotto sono marcati **`Create`** (nessun file di progetto esistente da modificare o eliminare).

| Path relativo al repository | Azione | Milestone | Responsabilità |
| --- | --- | --- | --- |
| `.gitignore` | `Create` | M0 | Esclude `./reference/`, `local.properties`, `keystore.properties`, `*.jks`, `.gradle/`, `build/`. |
| `LICENSE` | `Create` | M1 | Licenza MIT del progetto Android. |
| `NOTICE.md` | `Create` | M1 | Attribuzione formale e testi integrali MIT di `gerkensm/smart-recipe` e `alexeibespalov/smart-recipe-for-claude`. |
| `settings.gradle.kts`, `build.gradle.kts`, `gradle.properties` | `Create` | M0 | Configurazione root Gradle, repository Maven Central / Google e plugin. |
| `gradle/libs.versions.toml` | `Create` | M0 | Version catalog pinnato (Sez. 7). |
| `gradlew`, `gradlew.bat`, `gradle/wrapper/gradle-wrapper.properties`, `gradle/wrapper/gradle-wrapper.jar` | `Create` | M0 | Gradle Wrapper `8.11.1`. |
| `app/build.gradle.kts`, `app/proguard-rules.pro` | `Create` | M0 (aggiornato M3 per signing/R8) | Modulo Android, dipendenze, regole R8 per `kotlinx.serialization` e OkHttp. |
| `app/src/main/AndroidManifest.xml` | `Create` | M0 (Share intent M2) | Permessi, `allowBackup="false"`, `networkSecurityConfig`, `MainActivity` `singleTop`. |
| `app/src/main/res/values/strings.xml`, `app/src/main/res/values/themes.xml` | `Create` | M0 | Risorse base app e tema splash/host. |
| `app/src/main/res/xml/network_security_config.xml`, `backup_rules.xml`, `data_extraction_rules.xml` | `Create` | M0 | Policy TLS-only ed esclusione backup locale/cloud. |
| `app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml`, `ic_launcher_round.xml`, `drawable/ic_launcher_foreground.xml`, `drawable/ic_launcher_background.xml` | `Create` | M0 | Icona adaptive launcher. |
| `app/src/main/java/com/local/smartrecipesbridge/SmartRecipesApp.kt` | `Create` | M0 | `Application` + `AppContainer` (Manual DI). |
| `app/src/main/java/com/local/smartrecipesbridge/MainActivity.kt` | `Create` | M0 (esteso M2) | `enableEdgeToEdge()`, `NavHost`, gestione `ACTION_SEND` (`onCreate` + `onNewIntent`) con anti-retrigger su rotazione. |
| `app/src/main/java/com/local/smartrecipesbridge/core/auth/SecureCookieStore.kt` | `Create` | M0 | Cifratura cookie AES-256-GCM con `AndroidKeyStore` su `noBackupFilesDir` e recovery `GeneralSecurityException`. |
| `app/src/main/java/com/local/smartrecipesbridge/core/mc/McProtocolConfig.kt` | `Create` | M0 | Costanti `BASE_URL`, `PROXY_BYPASS_TOKEN`, `DEVICE_TYPE_ID = 13`, timeout e nomi cookie. |
| `app/src/main/java/com/local/smartrecipesbridge/core/mc/McCatalogs.kt` | `Create` | M0 | 6 `SupportedLocale`, `localeComplexityIds`, 23 `categoryMeta`, `defaultIngredientGroupName`, `createRecipeUrl`. |
| `app/src/main/java/com/local/smartrecipesbridge/core/mc/McErrors.kt` | `Create` | M0 | `sealed class McApiError` (`SessionExpired`, `ApiBlockedOrChanged`, `RejectedCategories`, `ServerValidationError`, `NetworkError`). |
| `app/src/main/java/com/local/smartrecipesbridge/core/mc/McProxyClient.kt` | `Create` | M0 | Client OkHttp 4.x per `POST /proxy-api` (`getCurrentUser`, `listDrafts`, `createRecipe`, `setRecipeStatus`, `requestImageUploadUrl`, `getMedia`, `waitForMedia`) + `assertVendorResponse`. |
| `app/src/main/java/com/local/smartrecipesbridge/core/mc/PresignedMediaClient.kt` | `Create` | M3 | Client OkHttp separato senza cookie né header MC per `PUT` binario sugli URL pre-firmati. |
| `app/src/main/java/com/local/smartrecipesbridge/core/mc/ImagePreparer.kt` | `Create` | M3 | Downsampling anti-OOM, correzione orientamento `ExifInterface`, transcoding `image/jpeg` (max 1600 px, qualità 85%, <= 2 MB, stripping EXIF/GPS). |
| `app/src/main/java/com/local/smartrecipesbridge/core/storage/UserPreferencesRepo.kt` | `Create` | M1 | `DataStore<Preferences>` per `defaultLocale`, `hasFoodProcessor`, `defaultPublishMode`. |
| `app/src/main/java/com/local/smartrecipesbridge/core/storage/PendingRecipeCache.kt` | `Create` | M2 | Persistenza file JSON singolo in `cacheDir` (`{ rawJson, selectedImageUri?, createdDraftId? }`). |
| `app/src/main/java/com/local/smartrecipesbridge/core/recipe/JsonSanitizer.kt` | `Create` | M1 | Estrazione JSON string-aware da testo chat / fence Markdown, BOM/NBSP, cap 512 KB. |
| `app/src/main/java/com/local/smartrecipesbridge/core/recipe/RecipeInput.kt` | `Create` | M1 | Modelli `@Serializable` (`RecipeInput`, `StepMode` 19 sottotipi, `RecipeInputNormalizer`). |
| `app/src/main/java/com/local/smartrecipesbridge/core/recipe/SmartRecipePayload.kt` | `Create` | M1 | DTO `@Serializable` 1:1 con `SmartRecipePayloadSchema` upstream. |
| `app/src/main/java/com/local/smartrecipesbridge/core/recipe/ValidationResult.kt` | `Create` | M1 | `ValidationIssue(code, severity, stepIndex, fieldPath, message)` e `ValidationResult`. |
| `app/src/main/java/com/local/smartrecipesbridge/core/recipe/Mc3HardwareValidator.kt` | `Create` | M1 | Validatore deterministico per tutti i 19 modi, lunghezze, cardinalità e `foodProcessor`. |
| `app/src/main/java/com/local/smartrecipesbridge/core/recipe/MonsieurCuisineMapper.kt` | `Create` | M1 | Mapping `RecipeInput` + `McCatalogs` + `mediaIds?` -> `SmartRecipePayload`. |
| `app/src/main/java/com/local/smartrecipesbridge/core/recipe/PromptBriefGenerator.kt` | `Create` | M1 | Generatore offline Prompt Brief Gemini (parametrizzato su `locale`, `hasFoodProcessor`) e formattatore report errori per Gemini. |
| `app/src/main/java/com/local/smartrecipesbridge/ui/theme/Theme.kt` | `Create` | M0 | Material 3 light/dark + Dynamic Color API 31+ con fallback API 26–30. |
| `app/src/main/java/com/local/smartrecipesbridge/ui/auth/AuthScreen.kt`, `AuthViewModel.kt` | `Create` | M0 | WebView SSO hardened, allowlist HTTPS, wipe post-login, fallback manuale `AlertDialog`. |
| `app/src/main/java/com/local/smartrecipesbridge/ui/home/HomeScreen.kt`, `HomeViewModel.kt` | `Create` | M0 (minimale), completato M2 | Stato connessione, `Copia prompt per Gemini`, `Incolla da Appunti`, ricezione Share Intent. |
| `app/src/main/java/com/local/smartrecipesbridge/ui/preview/RecipePreviewScreen.kt`, `RecipePreviewViewModel.kt` | `Create` | M2 (esteso M3 per foto) | Anteprima ricetta, box errori + `Copia errori per Gemini`, upload state machine, recovery scadenza sessione, retry `PATCH`. |
| `app/src/main/java/com/local/smartrecipesbridge/ui/settings/SettingsScreen.kt`, `SettingsViewModel.kt` | `Create` | M2 | Lingua, toggle `foodProcessor`, default pubblicazione, test connessione, cookie manuale, logout, licenze MIT. |
| `app/src/main/java/com/local/smartrecipesbridge/ui/library/AccountRecipesScreen.kt`, `AccountRecipesViewModel.kt` | `Create` | M3 | Elenco ricette `size = 50` + `Carica altri` + spostamento nel cestino con conferma. |
| `app/src/test/resources/golden_risotto_payload.json`, `upstream_valid_soup_input.json` | `Create` | M1 | Fixture golden JSON derivate da `test/fixtures/mc-recipes.ts` e caso `it-IT`. |
| `app/src/test/java/com/local/smartrecipesbridge/core/recipe/JsonSanitizerTest.kt` | `Create` | M1 | Unit test estrazione JSON. |
| `app/src/test/java/com/local/smartrecipesbridge/core/recipe/Mc3HardwareValidatorTest.kt` | `Create` | M1 | Unit test confini 19 modi, reverse/heat, `foodProcessor`, `description`. |
| `app/src/test/java/com/local/smartrecipesbridge/core/recipe/MonsieurCuisineMapperTest.kt` | `Create` | M1 | Unit test golden JSON su 6 locale e casi `recipes.test.ts`. |
| `app/src/test/java/com/local/smartrecipesbridge/core/recipe/PromptBriefGeneratorTest.kt` | `Create` | M1 | Unit test inclusione/esclusione `foodProcessor` e `locale`. |
| `app/src/test/java/com/local/smartrecipesbridge/core/mc/McProxyClientTest.kt` | `Create` | M0 (esteso M2–M3) | Test `MockWebServer` su `/proxy-api`, header, `110002`, `40008`, `40004`, `403`, `assertVendorResponse`. |
| `app/src/test/java/com/local/smartrecipesbridge/core/mc/PresignedMediaUploadTest.kt` | `Create` | M3 | Test `MockWebServer` upload 3-step + assenza cookie/header MC sui `PUT`. |
| `app/src/test/java/com/local/smartrecipesbridge/core/storage/PendingRecipeCacheTest.kt` | `Create` | M2 | Test persistenza, ripristino `createdDraftId` e pulizia. |
| `app/src/test/java/com/local/smartrecipesbridge/ui/preview/RecipePreviewViewModelTest.kt` | `Create` | M2 | Test macchina a stati upload, recovery `SessionExpired` e retry idempotente `PATCH`. |

---

### 9. Specifiche Azionabili per Modulo Core e UI

#### 9.1 `McCatalogs.kt` (Dati Statici Verificati da Upstream)

| `SupportedLocale` | `lang` | `complexityIds` (`easy` / `medium` / `hard`) | `defaultIngredientGroupName` | `createRecipeUrl` (`Referer`) |
| --- | --- | --- | --- | --- |
| `it-IT` | `it` | `109` / `100` / `105` | `"Ingredienti"` | `https://www.monsieur-cuisine.com/it/create-recipe?devices=mc-smart` |
| `en-US` | `en` | `22` / `16` / `20` | `"Ingredients"` | `https://www.monsieur-cuisine.com/en/create-recipe?devices=mc-smart` |
| `de-DE` | `de` | `142` / `99` / `104` | `"Allgemeine Zutaten"` | `https://www.monsieur-cuisine.com/de/create-recipe?devices=mc-smart` |
| `fr-FR` | `fr` | `108` / `98` / `103` | `"Ingrédients"` | `https://www.monsieur-cuisine.com/fr/creer-une-recette?devices=mc-smart` |
| `pl-PL` | `pl` | `159` / `102` / `106` | `"Składniki"` | `https://www.monsieur-cuisine.com/pl/create-recipe?devices=mc-smart` |
| `cs-CZ` | `cs` | `537` / `536` / `538` | `"Suroviny"` | `https://www.monsieur-cuisine.com/cs/vytvorit-recept?devices=mc-smart` |

ID categorie statiche valide (`categoryIds`, max 8 elementi unici): `220` (saucesAndDips), `228` (soupsAndStews), `236` (salads), `244` (sideDishes), `252` (snacks), `260` (mainDishes), `268` (babyFood), `276` (drinks), `284` (onePotAllInOne), `308` (desserts), `316` (baking), `324` (breakfast), `332` (dinner), `340` (starters), `348` (jamAndJelly), `471` (germanCuisine), `472` (frenchCuisine), `473` (italianCuisine), `498` (polishCuisine), `499` (spanishCuisine), `554` (foodProcessor), `579` (vegan), `588` (vegetarian).

URL ricetta per `Referer` su `PATCH` (`recipeUrl(recipeId, locale)`): `createRecipeUrl(locale) + "&recipe-id=" + recipeId`.

#### 9.2 `JsonSanitizer.kt`

Algoritmo deterministico eseguito su `Dispatchers.Default`:

1. Rifiuta input > 512 KB (`Failure.InputTooLarge`).
2. Rimuove UTF-8 BOM (`\uFEFF`) iniziale e sostituisce NBSP (`\u00A0`) fuori stringa con spazio normale.
3. Raccoglie tutti i blocchi fenced (```` ```json ... ``` ```` con priorità, poi fence generici ```` ``` ... ``` ````) e prova a decodificare ciascun blocco come `JsonObject`; restituisce il primo blocco valido.
4. Se nessun blocco fenced è valido, esegue una scansione **JSON-string-aware** (tracciando stato `inString` e caratteri escapati `\"` / `\\`) per estrarre ogni oggetto bilanciato `{ ... }` a profondità 0, restituendo il primo candidato decodificabile come `JsonObject`.
5. Se nessun oggetto JSON è estraibile, restituisce `Failure.NoValidJsonObject(reason)`.

#### 9.3 Matrice Completa `Mc3HardwareValidator.kt` (19 Modalità)

Griglie discrete di temperatura (°C):

- `HEATING_STEPS`: `[0, 37, 40, 45, 50, 55, 60, 65, 70, 75, 80, 85, 90, 95, 100, 105, 110, 115, 120, 125, 130]`
- `LOW_STEPS`: `[37, 40, 45, 50, 55, 60, 65, 70, 75, 80, 85, 90, 95]`
- `FERMENTATION_STEPS`: `[37, 40, 45, 50, 55, 60, 65]`
- `HEAT_WATER_STEPS`: `[37, 40, 45, 50, 55, 60, 65, 70, 75, 80, 85, 90, 95, 100]`

| `mode.type` (`RecipeInput`) | `mode.type` API | Regole bloccanti (`Severity.ERROR`) |
| --- | --- | --- |
| `none` | `null` | Nessun parametro macchina; `description` 0..240 char. |
| `scale` | `"scale"` | `grams` intero `5..5000`; `description` 0..240 char. |
| `turbo` | `"turbo"` | `seconds` intero `1..20`; `description` 0..240 char. |
| `manualCooking` | `"customized"` | `temperature` in `HEATING_STEPS`; `time = minutes*60 + seconds` in `1..5940` (`seconds` in `0..59`); `speed` in `1..10`; se `temperature > 0` allora `speed <= 3`; se `rotationDirection == "left"` allora `speed <= 3`; se `speed >= 7` allora `time <= 600`; `description` deve essere `""`. |
| `roast` | `"roasting"` | `temperature` in `HEATING_STEPS`; `time` `0..840` s; `description == ""`. |
| `solidDoughKnead` | `"kneading_solid_dough"` | `time` `45..240` s; `description == ""`. |
| `softDoughKnead` | `"kneading_soft_dough"` | `time` `45..240` s; `description == ""`. |
| `liquidDoughKnead` | `"kneading_liquid_dough"` | `time` `45..360` s; `description == ""`. |
| `steam` | `"steaming"` | `time` `0..3600` s; `description == ""`. |
| `sousVide` | `"sous_vide"` | `temperature` intero `40..85` (passo 1 °C); `time` `900..43200` s (15–720 min); `description == ""`. |
| `slowCooking` | `"slow_cooking"` | `temperature` in `LOW_STEPS`; `time` `900..28800` s (15–480 min); `description == ""`. |
| `cookingEggs` | `"cooking_eggs"` | `size` in `small\|medium\|large`; `texture` in `soft\|waxy_soft\|hard`; `description == ""`. |
| `precleaning` | `"precleaning"` | `duration` in `short\|long`; `description == ""`. |
| `fermentation` | `"fermentation"` | `temperature` in `FERMENTATION_STEPS`; `time` `1800..43200` s (30–720 min); `description == ""`. |
| `riceCooking` | `"rice_cooking"` | `time` `1200..2400` s; `description == ""`. |
| `foodProcessor` | `"food_processor"` | Bloccato se `hasFoodProcessor == false`; `time` `1..300` s; `description == ""`. |
| `puree` | `"puree"` | `time` `30..120` s; `description == ""`. |
| `smoothie` | `"smoothie"` | `time` `30..120` s; `description == ""`. |
| `heatWater` | `"heat_water"` | `temperature` in `HEAT_WATER_STEPS` (nessun campo tempo); `description == ""`. |

Vincoli strutturali aggiuntivi di `Mc3HardwareValidator`:

- `schemaVersion == 1`; `title` 1..120 char; `description` 0..2000 char.
- `settings.locale` (se presente) in `SupportedLocale`; `complexity` valido per il `locale` risolto.
- `categoryIds`: 0..8 elementi unici appartenenti al catalogo statico.
- `nutrients`: `name` in `calories | carbohydrate | fat | protein`, `amount >= 0`.
- `servingSize`: `amount` `1..24`, `unit` 1..40 char, `instruction` 0..4000 char, `preparationTime` `1..1440`, `readyInTime` `1..2880`.
- `ingredientGroups`: >= 1 gruppo; ogni gruppo `name` 0..80 char e >= 1 ingrediente (`name` 1..120 char, `unit` 0..30 char, `amount` non vuoto).
- `steps`: >= 1 step; ogni step `title` 1..80 char.

#### 9.4 `MonsieurCuisineMapper.kt` (Mapping Campo-per-Campo)

- Campi fissi payload: `status = "draft"`, `source = "member"`, `deviceTypeIds = listOf(13)`, `allowSocialSharing = false`, `servingSizes[0].maxServing = null`, `servingSizes[0].isDefault = true`, `servingSizes[0].order = 0`.
- `thumbnail`: `{ portraitMediaId = thumbnailMediaId, landscapeMediaId = thumbnailMediaId }`; `detailsImage`: `{ portraitMediaId = detailsMediaId, landscapeMediaId = detailsMediaId }` (`null` in MVP).
- `nutrients[].amount`: arrotondato con `roundToInt()`.
- `ingredientGroups`: `order = groupIndex` (**0-based**), `isDefault = (groupIndex == 0)`, `name = group.name.trim().ifEmpty { if (groupIndex == 0) catalog.defaultIngredientGroupName else "${catalog.defaultIngredientGroupName} ${groupIndex + 1}" }`.
- `ingredients`: `order = ingredientIndex + 1` (**1-based**), `amount = ingredient.amount.toString()`, `systemIngredientId = null`, `ingredientCategory = null`, `iconUrl = null`.
- `steps`: `order = stepIndex` (**0-based**), `duration = null`, `videoMedia = null`, `title = step.title.take(80)`, `description = if (mode in {none, scale, turbo}) step.description.take(240) else ""`.
- Mapping `mode`:
  - `none` -> `null`;
  - `manualCooking` -> `type = "customized"`, `modeSetting = null`, `deviceSettings = [{ order = 0, temperature, time, speed, clockwise = (rotationDirection == "right") }]`;
  - `scale` -> `modeSetting = null`, `deviceSettings = [{ order = 0, weight = grams }]`;
  - `heatWater` -> `modeSetting = null`, `deviceSettings = [{ order = 0, temperature }]`;
  - `cookingEggs` -> `modeSetting = { size, texture }`, `deviceSettings` **omesso**;
  - `precleaning` -> `modeSetting = { duration }`, `deviceSettings` **omesso**;
  - Tutti gli altri modi tempo / temperatura+tempo -> `modeSetting = null`, `deviceSettings = [{ order = 0, time, temperature? }]`.

#### 9.5 `AuthScreen.kt`, `SecureCookieStore.kt` e `ErrorReportFormatter`

- **`AuthScreen.kt`:** `WebSettings`: `javaScriptEnabled = true`, `domStorageEnabled = true`, `allowFileAccess = false`, `allowContentAccess = false`, `mixedContentMode = MIXED_CONTENT_NEVER_ALLOW`; `CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true)`; `WindowManager.LayoutParams.FLAG_SECURE` attivo sullo schermo auth; `shouldOverrideUrlLoading` accetta solo `https://` verso `www.monsieur-cuisine.com` e `accounts.lidl.com` (blocca `file://`, `content://`, `intent://`, `javascript:`); `onReceivedSslError` chiama sempre `handler.cancel()`. Al caricamento di pagine su `www.monsieur-cuisine.com`, chiama `CookieManager.getInstance().flush()`, legge i cookie di `https://www.monsieur-cuisine.com` e `https://www.monsieur-cuisine.com/{lang}/`, verifica presenza di `wordpress_logged_in_*` e `lidl_sso_id_token`, aggiunge `wp-wpml_current_language={lang}` se assente, invoca `getCurrentUser()`, salva in `SecureCookieStore` e poi esegue `removeAllCookies` + `flush()` + `WebStorage.getInstance().deleteAllData()` + `webView.clearCache(true)`.
- **`SecureCookieStore.kt`:** genera/recupera chiave simmetrica `AES/GCM/NoPadding` (256 bit, `KeyProperties.PURPOSE_ENCRYPT or PURPOSE_DECRYPT`) in `AndroidKeyStore` con alias `"mc_session_cookie_key"`. Salva `[12 byte IV][ciphertext + 16 byte tag]` in `File(context.noBackupFilesDir, "mc_session.bin")`. Qualsiasi `GeneralSecurityException` o file troncato cancella il file e restituisce `null`.
- **Template `Copia errori per Gemini` (`PromptBriefGenerator.kt`):**

  ```text
  Il JSON generato viola i seguenti vincoli di Monsieur Cuisine Smart (MC3.0):
  - Step <N> (<fieldPath>): <message>
  ...
  Correggi solo i campi indicati rispettando lo schema RecipeInput (schemaVersion: 1) e restituisci un singolo oggetto JSON RFC 8259 senza testo aggiuntivo.
  ```

---

### 10. Roadmap a Milestone e Checkpoint Verificabili

#### Milestone 0 — Auth Spike & Connettività Reale (Abbattimento Rischio #1)

- Generare il progetto Android Gradle con versioni pinnate (Sez. 7), `.gitignore`, `AndroidManifest.xml`, `network_security_config.xml`, `SmartRecipesApp` (`AppContainer`) e `Theme.kt`.
- Implementare `McProtocolConfig`, `McCatalogs`, `McErrors`, `SecureCookieStore`, `McProxyClient` (`getCurrentUser`, `listDrafts`), `AuthScreen` (WebView SSO + wipe post-login + fallback `AlertDialog` cookie) e una `HomeScreen` minimale di stato connessione + pulsante login.
- Scrivere `McProxyClientTest` (`MockWebServer`) su busta `/proxy-api`, header obbligatori, `code == 110002`, `401`, `403` WAF e `assertVendorResponse`.
- **Checkpoint M0:** `./gradlew assembleDebug test` passa con exit code 0; verifica su dispositivo fisico Android dell'intero ciclo `login WebView -> wipe WebView -> chiusura/riapertura app -> getCurrentUser() + listDrafts(size=1) OK`.

#### Milestone 1 — Core Domain Offline, Cataloghi e Prompt Brief

- Creare `LICENSE` e `NOTICE.md` con attribuzione integrale MIT (Appendice B).
- Implementare `UserPreferencesRepo` (`DataStore<Preferences>`), `JsonSanitizer`, `RecipeInput` (+ normalizzatore), `SmartRecipePayload`, `ValidationResult`, `Mc3HardwareValidator`, `MonsieurCuisineMapper` e `PromptBriefGenerator` (+ template errori Gemini).
- Portare le fixture upstream (`upstream_valid_soup_input.json`, `golden_risotto_payload.json`) e implementare `JsonSanitizerTest`, `Mc3HardwareValidatorTest`, `MonsieurCuisineMapperTest`, `PromptBriefGeneratorTest`.
- **Checkpoint M1:** `./gradlew assembleDebug test` passa con exit code 0 e 100% di test verdi sulle 19 modalità e sui 6 locale.

#### Milestone 2 — MVP End-to-End (Import -> Anteprima -> Invio & Recovery)

- Completare `HomeScreen` (`Incolla da Appunti`, `Copia prompt per Gemini`) e gestire `ACTION_SEND text/plain` in `MainActivity` (`onCreate` + `onNewIntent` con conferma sovrascrittura).
- Implementare `PendingRecipeCache` (`cacheDir`), `RecipePreviewScreen` (anteprima completa, errori bloccanti + `Copia errori per Gemini`, scelta `private-publish` vs `draft`, macchina a stati invio con lock CTA, retry automatico `40008` senza categorie, recovery `SessionExpired` con rientro automatico e retry idempotente sul solo `PATCH`), e `SettingsScreen` (lingua, `foodProcessor`, default pubblicazione, test connessione, cookie manuale, logout, licenze MIT).
- Scrivere `PendingRecipeCacheTest`, `RecipePreviewViewModelTest` ed estendere `McProxyClientTest` (`createRecipe`, `40008`, `40004`, `setRecipeStatus`).
- **Checkpoint M2:** `./gradlew assembleDebug test lint` passa con exit code 0; test E2E su dispositivo fisico con una ricetta `it-IT` (es. Risotto allo zafferano) verificando la comparsa nella libreria privata sul touchscreen dell'MC3.0.

#### Milestone 3 — Media, Libreria Account e Build Release (Post-MVP)

- Implementare `ImagePreparer` (Photo Picker -> downsampling -> rotazione `ExifInterface` -> JPEG max 1600 px / 85% / <= 2 MB senza EXIF) e `PresignedMediaClient` (OkHttp separato senza cookie/header MC), integrando in `RecipePreviewScreen` l'upload 3-step (`requestImageUploadUrl` x2 -> `PUT` x2 con stesso JPEG -> `waitForMedia`) **prima** di `createRecipe`.
- Implementare `AccountRecipesScreen` (`listDrafts(size=50)` + `Carica altri` + spostamento nel cestino `PATCH status: "trash"` con `AlertDialog` di conferma).
- Configurare firma `release` via `keystore.properties`/env vars, `isMinifyEnabled = true` e `proguard-rules.pro`.
- Scrivere `PresignedMediaUploadTest` (verifica assenza cookie MC sui `PUT` e polling `waitForMedia`) e test `AccountRecipesViewModel`.
- **Checkpoint M3:** `./gradlew assembleRelease test lint` passa con exit code 0; installazione APK release firmata su dispositivo fisico e verifica serializzazione/deserializzazione sotto R8.

---

### 11. Test Plan Automatizzato

| Suite | Milestone | Casi obbligatori (Happy Path & Edge Cases) | Fonte upstream di riferimento |
| --- | --- | --- | --- |
| `JsonSanitizerTest` | M1 | JSON puro; fence ```` ```json ````; fence nudo ```` ``` ````; testo conversazionale con graffe `{}` prima/dopo; graffe dentro stringhe JSON escapate; blocchi multipli; BOM `\uFEFF` e NBSP `\u00A0`; input > 512 KB rifiutato; JSON malformato. | Specifica `JsonSanitizer` |
| `Mc3HardwareValidatorTest` | M1 | Confini di tutte le 19 modalità; `manualCooking` con `speed == 0` rifiutato; `speed > 3` con `temperature > 0` rifiutato; `speed > 3` con `rotationDirection == "left"` a 0 °C rifiutato; `speed 7..10` == 600 s accettato vs 601 s rifiutato; `heatWater` 100 °C valido vs 97 °C rifiutato; `foodProcessor` bloccato se `hasFoodProcessor == false`; `description` non vuota rifiutata su modi automatici; chiavi sconosciute rifiutate (`ignoreUnknownKeys = false`). | `test/recipe-checks.test.ts`, `test/recipes.test.ts` |
| `MonsieurCuisineMapperTest` | M1 | Confronto golden JSON su `validSoup`, `soupWithStep6Mode` e ricetta `it-IT`; arrotondamento nutrienti (`24.9 -> 25`); `cookingEggs.waxy_soft` con `modeSetting` e senza `deviceSettings`; `manualCooking` `clockwise = !reverse`; `ingredient.order` 1-based vs `step.order` e `ingredientGroup.order` 0-based; `ingredient.amount` come `String`; fallback nome gruppo ingredienti vuoto su tutti i 6 locale (`code 40004`). | `test/fixtures/mc-recipes.ts`, `test/recipes.test.ts`, `test/mc-publish.test.ts` |
| `PromptBriefGeneratorTest` | M1 | Presenza/assenza `foodProcessor` nel prompt in base al toggle; injection del `locale` corretto; formattazione report errori con `stepIndex` e `fieldPath`. | `src/pipeline/assistant-recipes.ts` |
| `McProxyClientTest` | M0, M2 | Verifica `POST /proxy-api`, tutti gli header (`x-bypass-cdn`, `device-type`, `X-Request-ID`, `Referer` localizzato per `fr-FR`/`cs-CZ`/`it-IT`, `Cookie`); HTTP 200 con `code == 110002` e `ExpiredAuthCookieException` -> `SessionExpired`; HTTP `401` -> `SessionExpired`; HTTP `403` -> `ApiBlockedOrChanged` (no loop login); risposta vendor malformata -> `ApiBlockedOrChanged`; `createRecipe` `code == 40008` -> retry automatico con `categoryIds = []`; `PATCH` `code == 40004`; `PATCH status: "trash"`. | `test/mc-publish.test.ts`, `src/mc/client.ts` |
| `PendingRecipeCacheTest` e `RecipePreviewViewModelTest` | M2 | Persistenza e ripristino ricetta + `createdDraftId` dopo ricreazione ViewModel; recovery `SessionExpired` -> ritorno in anteprima senza perdita dati; fallimento `PATCH private-publish` dopo `createRecipe` OK -> retry esegue solo `PATCH` senza ricreare bozza; lock CTA contro doppio tap. | `src/devices/mc/adapter.ts` |
| `PresignedMediaUploadTest` | M3 | Sequenza `requestImageUploadUrl` (`_details`, `_thumbnail`) -> 2 `PUT` con stesso JPEG -> verifica che i `PUT` **non** contengano header `Cookie`, `x-bypass-cdn`, `device-type` -> polling `waitForMedia` fino a stato pronto e gestione timeout 30 tentativi. | `src/mc/client.ts` |

---

### 12. Criteri di Accettazione (Definition of Done)

1. **Autenticazione e igiene WebView:** accesso a `monsieur-cuisine.com` via `AuthScreen` su dispositivo fisico Android concluso con `getCurrentUser()` valido, salvataggio cifrato in `AndroidKeyStore` (`noBackupFilesDir`) e svuotamento verificato di `CookieManager`/`WebStorage`/cache subito dopo il login (più verifica del fallback manuale cookie).
2. **Persistenza e recovery sessione:** sessione preservata tra riavvii dell'app; su `401`, `code == 110002`, `ExpiredAuthCookieException` o redirect HTML l'app apre `AuthScreen`, preserva la ricetta in `PendingRecipeCache` (`cacheDir`) e ritorna su `RecipePreviewScreen` senza perdita di dati né duplicazione bozze.
3. **Acquisizione e parsing da Gemini:** acquisizione di JSON tramite `ACTION_SEND` (`text/plain`) e `Incolla da Appunti` con estrazione string-aware da testo conversazionale, fence Markdown e BOM/NBSP, e rifiuto esplicito di chiavi sconosciute.
4. **Validazione deterministica MC3.0:** blocco dell'invio prima della chiamata HTTP per ogni violazione dei vincoli parametrici, strutturali e di accessorio `foodProcessor` definiti nella matrice della Sez. 9.3, con generazione del report copiabile per Gemini.
5. **Pubblicazione verificata:** su test automatizzati `MockWebServer` (inclusi retry `40008` e recovery `PATCH`) e su test E2E reale con MC3.0, la ricetta viene creata tramite `createRecipe` e, con pubblicazione privata attiva, transita a `status: "private-publish"` comparendo nella libreria privata sul touchscreen del robot dopo la sincronizzazione dell'account.
6. **Build, test, conformità e sicurezza:** `./gradlew assembleDebug test lint` (e `./gradlew assembleRelease test lint` in M3) terminano con exit code `0` e zero test falliti; `LICENSE` e `NOTICE.md` presenti nella root con attribuzione MIT completa; nessuna credenziale utente hardcoded e nessun backend intermedio di terze parti (la costante pubblica `x-bypass-cdn` del frontend web MC è isolata in `McProtocolConfig` e non costituisce una credenziale utente).

---

### 13. Appendice A — Prompt di Esportazione Gemini (Autosufficiente)

Questo testo è il template base generato da `PromptBriefGenerator` (dove `{{LOCALE}}` e la riga su `foodProcessor` vengono popolati dinamicamente dalle impostazioni dell'app):

```text
Converti la ricetta definita sopra in un singolo oggetto JSON RFC 8259 valido (senza testo esterno) conforme allo schema RecipeInput (schemaVersion: 1) per Monsieur Cuisine Smart (MC3.0), lingua {{LOCALE}}.

Struttura obbligatoria (nessuna chiave extra ammessa):
{
  "schemaVersion": 1,
  "title": "max 120 char",
  "description": "max 2000 char",
  "settings": { "locale": "{{LOCALE}}", "complexity": "easy | medium | hard" },
  "categoryIds": [/* opzionale, max 8 ID da: 220,228,236,244,252,260,268,276,284,308,316,324,332,340,348,471,472,473,498,499,554,579,588 */],
  "nutrients": [
    { "name": "calories", "unit": "kCal", "amount": 0 },
    { "name": "carbohydrate", "unit": "g", "amount": 0 },
    { "name": "fat", "unit": "g", "amount": 0 },
    { "name": "protein", "unit": "g", "amount": 0 }
  ],
  "servingSize": {
    "amount": 1..24,
    "unit": "porzioni",
    "instruction": "riassunto continuo max 4000 char",
    "preparationTime": 1..1440,
    "readyInTime": 1..2880,
    "ingredientGroups": [
      {
        "name": "nome gruppo non vuoto max 80 char",
        "ingredients": [
          { "name": "max 120 char", "amount": "stringa", "unit": "g|kg|ml|pezzi|...", "isOptional": false }
        ]
      }
    ],
    "steps": [
      { "title": "max 80 char", "description": "max 240 char solo per none/scale/turbo, altrimenti \"\"", "mode": { "type": "..." } }
    ]
  }
}

Valori ammessi per mode (campi esatti per ciascun type):
- none: { "type": "none" }
- scale: { "type": "scale", "grams": 5..5000 }
- turbo: { "type": "turbo", "seconds": 1..20 }
- manualCooking: { "type": "manualCooking", "temperature": 0|37|40|45|...|130, "minutes": 0..99, "seconds": 0..59, "speed": 1..10, "rotationDirection": "right"|"left" }
- roast: { "type": "roast", "temperature": 0|37|40|...|130, "minutes": 0..14, "seconds": 0..59 } (max 840 s)
- solidDoughKnead: { "type": "solidDoughKnead", "minutes": 0..4, "seconds": 0..59 } (45..240 s)
- softDoughKnead: { "type": "softDoughKnead", "minutes": 0..4, "seconds": 0..59 } (45..240 s)
- liquidDoughKnead: { "type": "liquidDoughKnead", "minutes": 0..6, "seconds": 0..59 } (45..360 s)
- steam: { "type": "steam", "minutes": 0..60, "seconds": 0..59 } (0..3600 s)
- sousVide: { "type": "sousVide", "temperature": 40..85, "minutes": 15..720, "seconds": 0..59 }
- slowCooking: { "type": "slowCooking", "temperature": 37|40|...|95, "minutes": 15..480, "seconds": 0..59 }
- cookingEggs: { "type": "cookingEggs", "size": "small"|"medium"|"large", "texture": "soft"|"waxy_soft"|"hard" }
- precleaning: { "type": "precleaning", "duration": "short"|"long" }
- fermentation: { "type": "fermentation", "temperature": 37|40|...|65, "minutes": 30..720, "seconds": 0..59 }
- riceCooking: { "type": "riceCooking", "minutes": 20..40, "seconds": 0..59 } (1200..2400 s)
- foodProcessor: { "type": "foodProcessor", "minutes": 0..5, "seconds": 0..59 } (1..300 s; {{FOOD_PROCESSOR_RULE}})
- puree: { "type": "puree", "minutes": 0..2, "seconds": 0..59 } (30..120 s)
- smoothie: { "type": "smoothie", "minutes": 0..2, "seconds": 0..59 } (30..120 s)
- heatWater: { "type": "heatWater", "temperature": 37|40|...|100 }

Regole obbligatorie MC3.0:
- In manualCooking: speed max 3 se temperature > 0 °C oppure se rotationDirection è "left"; speed 7..10 per max 600 secondi (10 minuti) per step; tempo totale 1..5940 s; temperature solo negli step discreti indicati.
- Split Instruction & Cooking Steps: sugli step con modalità automatiche (tutti eccetto none, scale, turbo) il display MC3.0 non mostra la description (che deve essere ""). Inserisci sempre uno step separato con mode "none" o "scale" per ogni aggiunta ingredienti, montaggio accessori o azione manuale prima dello step di cottura.
- Limiti culinari di carico MC3.0: capacità utile boccale max 3 L (2,5 L con liquidi caldi); modalità roast max 500 g di ingredienti solidi; modalità steam almeno 500 ml di acqua/liquido nel boccale; modalità heatWater max 1,5 L di acqua; dopo un impasto attendere 30 minuti prima di un secondo impasto; turbo solo sotto i 60 °C.
```

---

### 14. Appendice B — Licenze, Attribuzioni MIT e Disclaimer

- **Licenza di questo progetto:** MIT License (file `LICENSE` nella root del repository).
- **Attribuzioni obbligatorie (`NOTICE.md` e `SettingsScreen`):** il progetto riutilizza le definizioni del protocollo API, i cataloghi statici e le regole di validazione MC3.0 derivati dai seguenti repository open source con licenza MIT:
  - [gerkensm/smart-recipe](https://github.com/gerkensm/smart-recipe) — `Copyright (c) 2026 SmartRecipe contributors` / `Torben Gerkensmeyer`
  - [alexeibespalov/smart-recipe-for-claude](https://github.com/alexeibespalov/smart-recipe-for-claude) (commit `534ad61bfc1779c13ed989b10e9e96c8d5fa64aa`) — `Copyright (c) 2026 SmartRecipe contributors` e `Copyright (c) 2026 Torben Gerkensmeyer (original smart-recipe, https://github.com/gerkensm/smart-recipe)`
- **Testo MIT Permission Notice da includere integralmente in `NOTICE.md`:**

```text
Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

- **Disclaimer:** progetto indipendente per uso personale, non affiliato né approvato da Lidl, Silvercrest o Hoyer.
