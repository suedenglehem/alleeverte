# Appli AVTT (Tennis de Table, Allée Verte)

AVTT transforme les notifications WhatsApp du club en un planning de
présences automatique. L'application lit les messages des groupes du club sur
le téléphone, comprend qui vient, qui s'excuse et qui cherche un partenaire,
et met à jour le planning toute seule — localement, sans serveur.

La spec produit complète est dans
[`prd/RallyPulse_Android_WhatsApp_Club_Attendance_PRD.md`](prd/RallyPulse_Android_WhatsApp_Club_Attendance_PRD.md).

## Ce que fait AVTT

- **Capture** — AVTT écoute les notifications WhatsApp (via l'accès
  « Notifications » que vous accordez dans les réglages système). Les messages
  des groupes du club sont enregistrés : expéditeur, contenu, date réelle du
  message. Les notifications hors club sont ignorées.
- **Compréhension** — un modèle d'IA lit les messages et en tire des
  intentions : engagement à venir, venue incertaine, mise à jour, annulation,
  demande de partenaire de jeu, annonce du club. Deux moteurs au choix :
  - **LiteRT-LM (par défaut)** — le modèle Ministral-3 tourne **sur le
    téléphone** : aucun message ne quitte l'appareil.
    Le modèle utilisé : <https://huggingface.co/litert-community/Ministral-3-8B-Instruct-2512>
  - **API externe** — pour ceux qui préfèrent confier l'analyse à un service
    distant.
  Le prompt exact envoyé au modèle est documenté dans
  [`prompt.md`](prompt.md) (copie fidèle de `ExtractionPrompt.kt`).
- **Automatisme** — toutes les N minutes (réglable de 5 à 60, défaut 15, dans
  Paramètres), AVTT vérifie si de nouveaux messages sont arrivés ; si oui, le
  LLM les analyse ; si non, rien ne tourne. La date de la dernière analyse est
  visible dans Paramètres.
- **Planning** — la page Planning affiche les créneaux de la salle avec, sur
  chaque carte, les engagés du jour et la répartition Libre / Encadré /
  Indisponible. Un appui sur une bande de couleur ouvre le message WhatsApp
  d'origine. Le Planning déroule **deux semaines** (les 7 jours qui suivent +
  la semaine suivante, dates réelles affichées sous les jours) ; il ouvre le
  dimanche sur le LUNDI de la semaine suivante. Une annonce datée de la
  semaine prochaine (« je viens mardi prochain ») est donc visible en swipant.
- **Durée de vie** — les intentions extraites (qui vient, qui s'excuse, salle
  prise) vivent dans la base **indépendamment des messages** : quand un message
  est purgé (retention 7 jours, ou « purger »), son intention reste visible
  dans le Planning, avec le texte WhatsApp exact conservé en copie. Un message
  du dimanche qui annonce le mardi de la semaine suivante ne disparaît donc
  jamais avant le mardi.
- **Messages** — la page Messages montre les messages capturés, la recherche
  (en bas), les filtres centrés et les compteurs. Deux boutons dans le titre :
  **suspendre** (AVTT arrête d'écouter les notifications, avec confirmation ;
  au lancement suivant l'appli rappelle que la capture est arrêtée) et
  **purger** (supprime les messages qui n'ont rien apporté au planning —
  impossible pour un message qui a produit une intention utile).
- **Navigation** — un menu (engrenage, en haut à droite) sur toutes les pages :
  Planning, Messages, Paramètres, À propos.

## L'application

Vidéo de démonstration (navigation réelle sur téléphone) :
[`screenshots/video_demo.mp4`](screenshots/video_demo.mp4)

| Planning | Messages | Paramètres |
|---|---|---|
| ![Planning](screenshots/00-planning.jpg) | ![Messages](screenshots/32-messages.jpg) | ![Paramètres](screenshots/30-parametres.png) |

## Comment ça marche

1. **Le modèle vient avec l'appli.** Au premier lancement, l'application
   vérifie d'abord que le téléphone peut l'héberger : **au moins 4 Go d'espace
   libre** (le modèle fait ~2,34 Go) et **au moins 6 Go de RAM**. Si l'une des
   deux manque, l'application affiche un message d'erreur et **n'installe pas
   le modèle** (le téléchargement est refusé, rien n'est écrit). Si le
   téléphone est assez capable, elle demande l'accord de l'utilisateur puis
   télécharge le modèle (Ministral-3-3B-Reasoning, ~2,34 Go) depuis
   huggingface.co — une seule fois.
2. **Accès aux notifications.** Au premier lancement, l'aperçu d'onboarding
   demande d'activer l'accès « Notifications » pour AVTT dans les réglages
   système, d'activer les prévisions de messages dans WhatsApp, et de ne pas
   mettre les groupes du club en muet.
3. **Capture continue.** Un service de premier plan garde l'écoute vivante
   (les téléphones tuent les applications en arrière-plan). Chaque
   notification est filtrée (WhatsApp seulement), dédupliquée, normalisée,
   puis enregistrée dans une base locale (Room).
4. **Analyse périodique.** Un minuteur compare le nombre de messages à chaque
   période ; tout changement déclenche une passe du LLM sur les messages non
   encore analysés. Les verdicts sont stockés dans la base et la page Planning
   se met à jour d'elle-même (les écrans observent la base).
5. **Confidentialité.** Les captures vivent dans l'application, jamais sur un
   serveur. Avec LiteRT-LM, rien ne sort du téléphone. Avec une API externe,
   les messages partent vers le service que vous avez choisi et réglé — c'est
   votre décision, prise en connaissance de cause. Les exports et la base ne
   contiennent que le contenu des deux groupes du club.
   La clé API n'est jamais écrite dans le code ni dans les journaux.

- **API réseau local (debug)** — un bouton « API LAN pour tests d'ADB » dans
  l'écran de configuration de l'API externe (sous « Tester l'API ») expose les
  données de l'appli en HTTP simple sur le réseau wifi (`http://<ip>:8444`) :
  `/planning` (le Planning complet, deux semaines, mêmes règles que l'écran),
  `/events`, `/messages`, `/schedule`, `/health` — pour qu'un programme sur PC
  affiche les mêmes informations. **Sans authentification, réservé au réseau
  local** : à désactiver quand on a fini.

- **Gardien de capture** — une alarme système périodique (même période que
  l'analyse, 5 à 60 min) réveille l'appli même après une fermeture brutale du
  téléphone : elle maintient le service de capture, redemande l'écoute des
  notifications si le constructeur l'a coupée, et peut ramener l'écran d'AVTT.
  Réveil visible dans Paramètres (« Prochain réveil : hh:mm »), réglable par un
  interrupteur, se réarme tout seul après un redémarrage du téléphone.
  L'alarme exacte peut être refusée par certains constructeurs : l'appli bascule
  alors sur un réveil approximatif et le dit. À l'alarme s'ajoute un **gardien
  interne** (tâche JobScheduler persistée, tous les 15 min, survit au
  redémarrage) qui relance le service de capture et redemande l'écoute.
  Limite assumée : un **arrêt forcé** (force-stop) du téléphone supprime les
  alarmes et les tâches de l'appli — rien ne survit à un arrêt forcé sans
  root. Sur un téléphone Huawei/EMUI, pour que la capture tienne : régler le
  lancement de l'appli sur **manuel + démarrage automatique + reprise des
  notifications**, et l'optimisation de batterie sur **désactivée / non
  optimisée** pour AVTT.

## Construire

JDK **21** obligatoire (les bibliothèques LiteRT-LM sont en bytecode 21),
Android SDK 34. Version Android minimale : **Android 10** — la limite de
6 Go de RAM imposée par l'analyse sur l'appareil l'exige (le `minSdk = 26`
du build laisse installer l'appli sur plus ancien, mais le modèle y est
refusé : capture et Messages restent utilisables, pas l'analyse).

```powershell
$env:JAVA_HOME = 'H:\tools\jdk\jdk-21.0.5+11'
cd H:\vscode\alleverte
.\gradlew.bat assembleDebug testDebugUnitTest
```

Installer sur le téléphone :

```powershell
H:\Android\Sdk\platform-tools\adb.exe install -r app\build\outputs\apk\debug\app-debug.apk
```

## Limites assumées

- **Le modèle exige un téléphone assez costaud** : 4 Go d'espace libre et 6 Go
  de RAM minimum. En dessous, AVTT affiche une erreur et refuse d'installer le
  modèle — l'application reste utilisable (capture et Messages), sans
  l'analyse sur l'appareil.
- Une notification n'est pas un message : groupements, résumés et mises à jour
  sont normaux. AVTT enregistre ce qui arrive et l'étiquette honnêtement
  (« complet », « partiel ») — jamais de « tout est capturé » vert.
- La notification arrive plus tard que le message : AVTT retient l'heure réelle
  du message quand WhatsApp l'expose.
- Un groupe muet, le mode Ne pas déranger ou l'optimisation batterie peuvent
  empêcher la capture ; l'écran de diagnostic le signale.

## Structure du dépôt

```
app/src/main/java/dev/rallypulse/capture/
  MainActivity.kt                  navigation (Planning / Messages / Paramètres / À propos)
  capture/                         écoute des notifications, dédup, journal
  data/db                          base Room (messages, événements, groupes)
  data/extract                     LiteRT-LM (local) + API externe
  domain/                          planning, sémantique des créneaux, taxonomie
  ui/                              écrans Compose + AppViewModel
prompt.md                          le prompt envoyé au LLM, en clair
builds/                            APK livrables (jetés, versionnés par tampon)
tools/                             scripts d'aide (icônes, renommage)
prd/                               la spécification produit
```
