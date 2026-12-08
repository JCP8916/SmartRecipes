# SmartRecipes

App Android nativa (Kotlin / Jetpack Compose) che funge da bridge locale tra ricette generate in JSON (ad esempio tramite Gemini) e il proprio account **Monsieur Cuisine Smart (MC3.0)** su `monsieur-cuisine.com`.

> **Disclaimer:** Progetto indipendente per uso personale, non affiliato, sponsorizzato né approvato da Lidl, Silvercrest o Hoyer. Il protocollo web non è un'API pubblica ufficiale e potrebbe cambiare senza preavviso.

## Funzionalità principali

- **Accesso My Lidl locale e sicuro:** Login tramite WebView SSO con salvataggio cifrato dei cookie di sessione in **AndroidKeyStore (AES-256-GCM)** e pulizia immediata dei dati WebView dopo l'acquisizione. Nessun backend intermedio o telemetria.
- **Generatore di prompt per Gemini:** Copia con un tap il prompt calibrato per lo schema Monsieur Cuisine Smart (con lingua preferita e stato accessorio affettaverdure), pronto per ottenere un file `.json` o un blocco `json` isolato.
- **Importazione flessibile:** Supporta Android Share Sheet (testo o file `.json`), selettore file `.json` e incolla dagli appunti.
- **Validazione hardware MC3.0 offline:** Controlla tutte le 19 modalità step (cottura manuale, rosolare, impasti, vapore, sous-vide, slow cooking, bilancia, turbo, affettaverdure, ecc.) e i limiti hardware (temperatura, velocità, tempi, reverse) prima di inviare la ricetta, con export immediato degli errori per la correzione su Gemini.
- **Foto copertina opzionale:** Ridimensionamento JPEG lato client e rimozione dei metadati EXIF prima dell'upload presigned.
- **Pubblicazione privata o bozza:** Invio diretto al robot (`private-publish`) o salvataggio come bozza web (`draft`), più gestione dell'elenco ricette dell'account con spostamento nel cestino.
- **Interfaccia Material You:** Tema chiaro e scuro automatico in base al tema di sistema.
- **Aggiornamenti in-app:** Controllo automatico delle nuove versioni sulle GitHub Releases ufficiali con download integrato, verifica SHA-256 opzionale e avvio dell'installer di sistema (mantenendo accesso e impostazioni).

## Installazione (APK firmato)

### Download diretto da GitHub Releases

1. Vai nella pagina **[Latest Release](https://github.com/JCP8916/SmartRecipes/releases/latest)** e scarica `app-release.apk`.
2. Apri il file sul tuo dispositivo Android (Android 8.0 / API 26 o superiore).
3. Se richiesto, consenti l'installazione da origini sconosciute per il browser o il file manager usato.
4. Avvia **SmartRecipes**, tocca il badge account in alto a destra e accedi con il tuo account My Lidl.

### Aggiornamenti automatici con Obtainium

Se vuoi ricevere automaticamente le notifiche di aggiornamento direttamente da GitHub Releases tramite **[Obtainium](https://github.com/ImranR98/Obtainium)**:

1. Apri **Obtainium** su Android e tocca **Aggiungi app** (*Add App*).
2. Incolla l'URL del repository:
   ```text
   https://github.com/JCP8916/SmartRecipes
   ```
3. Tocca **Aggiungi** e poi **Installa**: Obtainium scaricherà automaticamente l'ultima release `app-release.apk` e ti avviserà a ogni nuova versione.

> **Nota:** Se avevi installato una precedente versione di sviluppo con `applicationId` diverso (`com.local.smartrecipesbridge`), puoi disinstallarla prima o dopo aver installato questa release (`io.github.jcp8916.smartrecipes`).

## Compilazione da sorgente

Requisiti: **JDK 17** e **Android SDK (API 35)**.

```bash
# Build debug + unit test + Android Lint
./gradlew assembleDebug test lint
```

### Build release firmata

Per produrre un APK release firmato localmente, crea un file `keystore.properties` nella root del progetto (già escluso da Git):

```properties
storeFile=/percorso/al/tuo/smartrecipes-release.jks
storePassword=LA_TUA_PASSWORD_STORE
keyAlias=smartrecipes
keyPassword=LA_TUA_PASSWORD_KEY
```

In alternativa puoi passare le variabili d'ambiente `MC_KEYSTORE_PATH`, `MC_KEYSTORE_PASSWORD`, `MC_KEY_ALIAS`, `MC_KEY_PASSWORD`, quindi eseguire:

```bash
./gradlew assembleRelease
```

L'APK firmato e ottimizzato con R8 viene generato in `app/build/outputs/apk/release/app-release.apk`.

## Licenza e attribuzioni

Rilasciato sotto licenza **MIT** — vedi [LICENSE](LICENSE) e [NOTICE.md](NOTICE.md).

Le definizioni del protocollo web MC3.0, i cataloghi statici e le regole di validazione derivano dai progetti open-source MIT:
- [gerkensm/smart-recipe](https://github.com/gerkensm/smart-recipe)
- [alexeibespalov/smart-recipe-for-claude](https://github.com/alexeibespalov/smart-recipe-for-claude)
