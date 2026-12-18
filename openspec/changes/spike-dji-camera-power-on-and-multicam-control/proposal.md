# Proposal

## Why

Il comportamento osservato con il telecomando TELESIN T13 (modello assunto: S5-RMT-03-TDJ) consente di accendere una camera alla volta, ma non più camere configurate in modalità multicamera. Prima di investire nell'infrastruttura completa, dobbiamo stabilire se uno smartphone Android possa avviare singolarmente le Action 4 e Action 5 Pro da spente e poi controllarle insieme per la registrazione.

## What Changes

- Verificare su videocamere reali il comportamento del T13 e del telefono, distinguendo spegnimento completo e sleep.
- Analizzare i riferimenti pubblici al protocollo DJI R SDK e stabilire cosa è riutilizzabile in un prototipo Android senza dipendere da un SDK DJI non disponibile per queste actioncam.
- Realizzare, dopo la verifica preliminare, un prototipo minimo per connessione e comando di registrazione BLE a una camera alla volta e a più camere accese.
- Misurare esiti e scarto temporale nell'avvio/arresto multicamera e documentare compatibilità per modello, firmware e telefono.
- Concludere con una decisione documentata sulla fattibilità dell'accensione phone-only da spente e sul controllo multicamera.

Il prototipo non deve richiedere hardware aggiuntivo durante l'uso. Eventuali strumenti di analisi radio usati solo durante le prove non fanno parte del prodotto.

## Capabilities

### New Capabilities

Nessuna: questo change è uno spike di fattibilità e non definisce ancora un comportamento durevole dell'applicazione.

### Modified Capabilities

Nessuna.

## Impact

- Modulo Android `:app`: possibile prototipo BLE isolato, solo dopo il gate di fattibilità.
- Action 4 e Action 5 Pro reali, T13 assunto e relativi firmware.
- Permessi Android Bluetooth e capacità GATT del telefono, da determinare prima di aggiungere dipendenze.
- Nessuna modifica all'interfaccia Android Auto o all'esperienza di prodotto completa.
