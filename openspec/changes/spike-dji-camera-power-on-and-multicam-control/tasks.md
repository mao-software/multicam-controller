# Tasks

## 1. Caratterizzazione hardware e protocollo

- [ ] 1.1 Registrare modello camera, firmware, stato iniziale (spenta manualmente oppure sleep/auto-spegnimento), modello Android/telefono e impostazione di pairing del TELESIN T13; verificare il completamento con una scheda di prova compilata per ogni unità disponibile.
- [ ] 1.2 Ripetere l'avvio di una sola camera e di più camere associate al T13, poi le prove disponibili con Mimo, separando spegnimento completo e sleep; verificare con una matrice che riporti esito, sequenza di pulsanti, tempi e stato osservato su ogni camera.
- [ ] 1.3 Confrontare i comandi e il flusso GATT pubblicati nel DJI R SDK demo e in `osmo-action-remote`, annotando limiti di compatibilità, licenze e differenze A4/A5 Pro; verificare con un breve rapporto tecnico e una lista di frame/capacità confermati contro ipotesi.

## 2. Prova di connessione a camera singola

- [ ] 2.1 Implementare nel prototipo Android la scansione e la connessione BLE GATT a una Actioncam già attiva, tenendo il trasporto isolato dal protocollo DJI; verificare su hardware reale la scoperta di `FFF0` e l'attivazione delle notifiche `FFF4` con scritture su `FFF5`.
- [ ] 2.2 Implementare handshake R SDK e decodifica dello stato per una camera; verificare su Action 4 e Action 5 Pro disponibili che arrivi uno stato valido con modello, batteria e spazio SD, registrando separatamente incompatibilità o campi assenti.
- [ ] 2.3 Implementare start/stop per la singola camera e confermare l'esito con lo stato di registrazione ricevuto dalla camera; verificare che playback, timeout e perdita GATT siano riportati come errore e non come successo.

## 3. Gate di accensione phone-only

- [ ] 3.1 Provare l'invio dallo smartphone del percorso di wake BLE documentato, senza hardware aggiuntivo, prima con una camera alla volta e distinguendo rigorosamente sleep da spegnimento completo; verificare annotando firmware, tipo di indirizzo advertiser disponibile, conferma di avvio e risultato per ogni modello.
- [ ] 3.2 Se una Action 5 Pro in sleep ignora il wake phone-only, verificare l'ipotesi dell'indirizzo pubblico e del requisito firmware rispetto ai limiti Android; concludere con una prova ripetibile e classificare il wake phone-only come riuscito, limitato o non fattibile per quella configurazione.
- [ ] 3.3 Eseguire la stessa prova separatamente sull'Action 4 senza trasferire conclusioni dall'Action 5 Pro; verificare con un esito registrato per modello/firmware e una spiegazione delle eventuali differenze.

## 4. Coordinamento multicamera

- [ ] 4.1 Estendere il prototipo a sessioni GATT indipendenti per due camere attive, aumentando poi il numero fino alle unità disponibili; verificare che ciascuna mantenga connessione e aggiornamenti di stato senza attribuire una notifica alla camera sbagliata.
- [ ] 4.2 Inviare start e stop a tutte le sessioni tramite coordinatore e raccogliere conferme per camera; verificare ogni prova con esito complessivo, errori individuali e intervallo temporale tra invio e conferme di registrazione.
- [ ] 4.3 Ripetere avvio/arresto per ciascun modello disponibile sul telefono target e sotto carico BLE realistico; verificare annotando numero di camere, disconnessioni, comandi falliti e scarto temporale osservato.

## 5. Decisione dello spike

- [ ] 5.1 Documentare esito go/no-go per accensione phone-only da spenta e per avvio/arresto multicamera, distinguendo le due capacità; verificare che il rapporto includa procedure ripetibili, telefoni, firmware, modelli, risultati, limiti e prossima decisione architetturale.
