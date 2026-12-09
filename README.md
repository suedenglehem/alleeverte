# Appli AVTT (Tennis de Table, Allée Verte)

**Statut : quasi terminée** — le cœur du produit fonctionne sur un vrai
téléphone : capture WhatsApp → analyse par IA → planning de présences, sans
intervention. La spec produit complète est dans
[`prd/RallyPulse_Android_WhatsApp_Club_Attendance_PRD.md`](prd/RallyPulse_Android_WhatsApp_Club_Attendance_PRD.md).

AVTT transforme les notifications WhatsApp du club en un planning de
présences automatique. L'application lit les messages des groupes du club sur
le téléphone, comprend qui vient, qui s'excuse et qui cherche un partenaire,
et met à jour le planning toute seule — localement, sans serveur.

## L'application

| Planning | Vos messages | Paramètres | À propos |
|---|---|---|---|
| ![Planning](screenshots/10-planning.png) | ![Messages](screenshots/20-messages.png) | ![Paramètres](screenshots/30-parametres.png) | ![À propos](screenshots/40-apropos.png) |

## Avancement

| Domaine | État |
|---|---|
| Capture des notifications WhatsApp (service de premier plan, dédup, filtrage) | ✅ en service |
| Compréhension IA locale (LiteRT-LM Qwen3-1.7B sur l'appareil) | ✅ en service |
| Analyse périodique (toutes les N min si nouveaux messages ; 5–60 min, défaut 15) | ✅ en service |
| Backend API externe (au choix, réglable dans l'appli) | ✅ en service |
| Planning (créneaux de la salle, engagés, Libre / Encadré / Indisponible) | ✅ en service |
| Flux « Vos messages » (recherche, filtres, statistiques) | ✅ en service |
| Installation du modèle : intégré à l'APK (« complet ») ou téléchargé avec accord (« léger ») | ✅ en service |
| Navigation (menu ⚙ : Planning / Messages / Paramètres / À propos), onboarding, confidentialité | ✅ en service |
| Validation terrain longue durée (plusieurs semaines, plusieurs téléphones) | 🔜 en cours |
| Finitions : polish des écrans, distribution (Play Store / sideload), tests d'export | 🔜 reste à faire |

## Ce que fait AVTT

- **Capture** — AVTT écoute les notifications WhatsApp (via l'accès
  « Notifications » que vous accordez dans les réglages système). Les messages
  des groupes du club sont enregistrés : expéditeur, contenu, date réelle du
  message. Les notifications hors club sont ignorées.
- **Compréhension** — un modèle d'IA lit les messages et en tire des
  intentions : engagement à venir, venue incertaine, mise à jour, annulation,
  demande de partenaire de jeu, annonce du club. Deux moteurs au choix :
  - **LiteRT-LM (par défaut)** — le modèle Qwen3-1.7B tourne **sur le
    téléphone** : aucun message ne quitte l'appareil.
  - **API externe** — pour ceux qui préfèrent confier l'analyse à un service
    distant.
- **Automatisme** — toutes les N minutes (réglable de 5 à 60, défaut 15, dans
  Paramètres), AVTT vérifie si de nouveaux messages sont arrivés ; si oui, le
  LLM les analyse ; si non, rien ne tourne. La date de la dernière analyse est
  visible dans Paramètres.
- **Planning** — la page Planning affiche les créneaux de la salle avec, sur
  chaque carte, les engagés du jour et la répartition Libre / Encadré /
  Indisponible. La page Messages montre les messages capturés, la recherche,
  les filtres et les statistiques.
- **Navigation** — un menu (engrenage, en haut à droite) sur toutes les pages :
  Planning, Messages, Paramètres, À propos.

## Comment ça marche

1. **L'installation apporte tout.** La version « AVTT complet » contient le
   modèle Qwen3-1.7B intégré dans l'APK : à la première ouverture il
   s'installe tout seul, sans réseau. La version légère demande l'accord de
   l'utilisateur puis télécharge le modèle depuis huggingface.co.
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

## Deux versions de l'application

| Version | Fichier | Modèle |
|---|---|---|
| AVTT complet | `builds/AVTT-complet-debug.apk` (~1,8 Go) | Qwen3-1.7B intégré à l'APK, aucun téléchargement |
| AVTT léger | `builds/AVTT-slim-debug.apk` (~61 Mo) | télécharge le modèle au premier lancement (avec accord) |

Le tampon de version affiché dans « À propos » indique la variante :
`avtt b <commit>` = complet, `avtt d <commit>` = léger.

## Construire

JDK **21** obligatoire (les bibliothèques LiteRT-LM sont en bytecode 21),
Android SDK 34.

```powershell
$env:JAVA_HOME = 'H:\tools\jdk\jdk-21.0.5+11'
cd H:\vscode\alleverte
.\gradlew.bat assembleDebug testDebugUnitTest   # version légère
$env:AVTT_BAKED_MODEL = '1'                     # version complète (modèle intégré)
.\gradlew.bat assembleDebug
```

Installer sur le téléphone :

```powershell
H:\Android\Sdk\platform-tools\adb.exe install -r app\build\outputs\apk\debug\app-debug.apk
```

## Limites assumées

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
builds/                            APK livrables (jetés, versionnés par tampon)
tools/                             scripts d'aide (icônes, renommage)
prd/                               la spécification produit
```
