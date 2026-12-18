# Design

## Context

Vedi `proposal.md` per motivazione e ambito. Il modulo `:app` è uno scheletro senza codice BLE o dipendenze DJI. DJI pubblica `Osmo-GPS-Controller-Demo`, un esempio R SDK per ESP32, non un SDK Android pronto all'uso. Il progetto `osmo-action-remote` documenta una sessione BLE funzionante soprattutto sulla Action 5 Pro; la compatibilità Action 4 e il multicamera del suo client Android non sono provati.

Il TELESIN T13 (S5-RMT-03-TDJ) è l'ipotesi di telecomando di riferimento. Le fonti DJI descrivono wake/sleep in modalità singola e non in multi-device; la prova dell'utente segnala accensione singola da camera spenta anche con T13 e comportamento analogo con Mimo. Va riprodotta distinguendo spegnimento completo e sleep e senza assumere che Mimo e T13 usino lo stesso trasporto.

## Goals / Non-Goals

**Goals:**
- Stabilire con una prova ripetibile se lo smartphone Android può avviare singolarmente una Actioncam completamente spenta.
- Separare il percorso di avvio della camera dalla connessione di controllo BLE quando la camera è attiva.
- Verificare connessioni indipendenti alle camere accese e comando multicamera di avvio/arresto, misurando esito e scarto temporale.
- Produrre un prototipo ridotto solo dove le prove preliminari mostrino un percorso tecnico plausibile.

**Non-Goals:**
- Implementare l'intera app, preview video, trasferimento media, impostazioni camera o flusso di pairing rifinito.
- Garantire sincronizzazione al frame o un limite di latenza prima di averlo misurato.
- Includere ESP32 o altro hardware esterno nel prodotto finale.
- Implementare Android Auto in questo change.

## Decisions

### Trattare avvio e controllo attivo come percorsi distinti

Prima si seleziona e avvia una camera alla volta usando il percorso che le prove confermeranno; si attende una conferma osservabile che sia attiva. Solo dopo si apre/riattiva la sessione BLE di controllo per ogni camera e si entra nella fase multicamera. Non si presume che un comando inviato in modalità multicamera possa avviare camere spente.

**Alternative considerate:** una sola connessione o un'unica trasmissione broadcast verso tutte le camere. Il protocollo R SDK documentato usa una sessione GATT e comandi indirizzati alla camera; perciò l'ipotesi da testare è una sessione per camera orchestrata dal telefono.

### Tenere il trasporto GATT separato dal protocollo DJI

Se il gate di fattibilità è superato, il prototipo Android manterrà distinti: scansione/connessione BLE GATT e coda operazioni; codec R SDK (frame, CRC, frammentazione e ricomposizione); sessione per camera; coordinatore che distribuisce comandi e raccoglie conferme. I riferimenti indicano il servizio `FFF0`, notifiche camera `FFF4`, scritture phone `FFF5`, richiesta/risposta di connessione `00/19` e notifiche di stato `1D/02`. I codici dei dispositivi Action 4 (`0xFF33`) e Action 5 Pro (`0xFF44`) devono essere riconosciuti.

**Alternative considerate:** integrare DJI Mobile SDK o incorporare direttamente l'app di riferimento. Non è stato trovato un Mobile SDK Android che supporti queste Actioncam; l'esempio DJI è ESP-IDF e il client aperto ha ambito e licenza da verificare prima di riuso del codice. Il protocollo pubblico è un riferimento per un'implementazione Android indipendente.

### Usare un gate esplicito per l'accensione phone-only

La fase iniziale registra esiti distinti per spegnimento manuale completo e sleep/auto-spegnimento, firmware, modello, app/procedura e telefono. Per Action 5 Pro il protocollo open source descrive un wake advertisement il cui esito dipende da firmware e tipo di indirizzo advertiser; Android normale non espone la scelta dell'indirizzo pubblico. Il risultato su Action 4 non va dedotto da quello su Action 5 Pro.

Se il telefono non può avviare una camera completamente spenta, lo spike registra la conclusione no-go per l'accensione phone-only e mantiene separato il risultato sul controllo BLE delle camere accese. Non si maschera un wake dallo sleep come accensione da spenta.

### Coordinare registrazione con fan-out e verifica per camera

A camere attive, inviare start/stop a tutte le sessioni con la minore serializzazione compatibile con le code GATT del telefono. Raccogliere risposta o stato di registrazione da ogni camera, registrare timeout/errori individuali e misurare il delta tra invio e conferma. La riuscita su alcune camere non deve essere presentata come riuscita di gruppo.

**Alternative considerate:** considerare il solo ritorno locale della scrittura BLE come prova di registrazione avviata. Questo conferma al più che il comando è stato accodato/inviato; lo stato camera è la verifica utile.

### Mantenere pairing essenziale

Usare la richiesta di associazione già prevista dal protocollo con conferma iniziale sulla camera; memorizzare solo le informazioni necessarie per riconnettere ogni camera e permettere all'utente di selezionarla. Non costruire in questo spike un wizard completo di gestione dispositivi.

## Risks / Trade-offs

- **Il T13 potrebbe svegliare una camera in sleep ma non avviarla da spegnimento completo** → fissare una procedura ripetibile e verificare lo stato prima di ciascuna prova.
- **Il telefono potrebbe non riprodurre il wake advertisement accettato dalla camera a causa dell'indirizzo Bluetooth** → fare questo test prima di investire nel coordinatore multicamera e documentare il limite del sistema operativo.
- **Action 4 e Action 5 Pro potrebbero divergere per firmware o protocollo** → provare ciascun modello e registrare versione firmware/device ID, senza generalizzare da una sola unità.
- **Il telefono potrebbe limitare connessioni GATT o notifiche simultanee** → aumentare gradualmente il numero di camere e registrare modello Android/telefono e disconnessioni.
- **Invio quasi simultaneo non garantisce frame sincronizzati** → dichiarare e misurare lo scarto osservato, senza promettere sincronizzazione non dimostrata.
- **Il codice del progetto di riferimento può avere vincoli di licenza o qualità diversi dal protocollo descritto** → controllare licenza e dipendenze; riutilizzare i concetti/protocollo senza copiare moduli prima della verifica.

## Migration Plan

Non si applica: è un change di ricerca e prototipazione locale. Ogni codice sperimentale, se realizzato dopo i test preliminari, dovrà restare isolato e rimovibile senza migrazioni di dati o cambiamenti al comportamento esistente.

## Open Questions

- Quali firmware e modelli esatti di Action 4/5 Pro sono disponibili per la prova?
- Quale telefono Android sarà usato come dispositivo target e quante camere compongono il gruppo iniziale?
- Il T13 usato in precedenza è effettivamente S5-RMT-03-TDJ? L'ipotesi è fissata per lo spike, da confermare se l'etichetta torna disponibile.
