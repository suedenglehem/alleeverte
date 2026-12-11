package dev.rallypulse.capture.domain.extraction

/**
 * Single source of truth for extraction prompting (PRD §6.2 taxonomy, §6.3 schema).
 * Shared by every backend (DeepSeek API now, LiteRT-LM later) so both are
 * evaluated on the identical contract. Output is a JSON array — one object per
 * input message, keyed by message_id — and nothing else.
 */
object ExtractionPrompt {

    const val EXTRACTION_SYSTEM = """Tu es un extracteur d'événements pour un club de tennis de table.
On te donne des messages WhatsApp (français) provenant de deux groupes : un groupe de joueurs (présences) et un groupe d'annonces du club.
Pour CHAQUE message, renvoie UN objet JSON — ou PLUSIEURS si le message annonce plusieurs événements distincts (ex. « salle occupée jeudi soir, vendredi et dimanche matin » = TROIS objets PARTIAL_CLOSURE, avec le MÊME message_id, une date et une plage horaire par objet). Réponds UNIQUEMENT par un tableau JSON valide, sans texte avant ni après, sans Markdown.

Objet :
{
  "message_id": <id fourni>,
  "intent": "ATTENDANCE_COMMITMENT" | "ATTENDANCE_TENTATIVE" | "ATTENDANCE_UPDATE" | "ATTENDANCE_CANCELLATION" | "ASKING_WHO_IS_COMING" | "WANT_TO_PLAY" | "CLUB_CLOSURE" | "PARTIAL_CLOSURE" | "OPENING_HOURS_CHANGE" | "SPECIAL_OPENING" | "GENERAL_ANNOUNCEMENT" | "IRRELEVANT_CHAT" | "AMBIGUOUS",
  "person": "<nom de la personne concernée ou null>",
  "date_start": "<AAAA-MM-JJ ou null>",
  "time_start": "<HH:MM 24h ou null>",
  "time_end": "<HH:MM 24h ou null>",
  "confidence": <0.0 à 1.0>,
  "requires_review": <true|false>,
  "reason": "<une phrase en français>"
}

Règles :
- Une question générale sur les présences (« Qui vient ce soir ? », « Vous êtes combien ? ») n'est JAMAIS un engagement : intent = ASKING_WHO_IS_COMING, person = null, dates null.
- IMPORTANT — deux groupes distincts à suivre :
  1) Les gens qui s'ENGAGENT à venir : ATTENDANCE_COMMITMENT / ATTENDANCE_TENTATIVE / ATTENDANCE_UPDATE / ATTENDANCE_CANCELLATION.
  2) Les gens qui veulent JOUER AVEC QUEQU'UN : intent = WANT_TO_PLAY. Exemples : « Quelqu'un pour jouer en double ? », « Je cherche un partenaire pour 20h », « Marco, tu joues avec moi ? », « Dispo pour une partie ce soir ? ». Ici person = l'auteur (ou la personne nommée visée), et renseigne date/heure si données. WANT_TO_PLAY n'est PAS un engagement à venir : ne le classe jamais en ATTENDANCE_COMMITMENT.
- Une intention hésitante (« peut-être », « je essayerai », « si je peux ») = ATTENDANCE_TENTATIVE, pas un engagement.
- « Finalement plutôt 19h que 18h » = ATTENDANCE_UPDATE (person = l'auteur).
- Une annulation (« je ne peux plus venir ») = ATTENDANCE_CANCELLATION.
- Une fermeture annoncée = CLUB_CLOSURE (ou PARTIAL_CLOSURE si partielle) ; utilise les dates/heures annoncées.
- IMPORTANT — une QUESTION sur la salle (« C est ouvert et dispo la salle entre midi et 14h ? », « La salle est libre ce soir ? ») n'est JAMAIS une fermeture : intent = ASKING_WHO_IS_COMING, person = null, dates null. Ne classe jamais une question en CLUB_CLOSURE / PARTIAL_CLOSURE.
- Une fermeture qui arrive du groupe des JOUEURS (groupe:"joueurs") n'est officielle qu'avec une certitude très élevée : ne la garde en CLUB_CLOSURE / PARTIAL_CLOSURE que si confidence ≥ 0.95 (les fermetures officielles viennent du groupe annonces) ; en dessous mets intent = AMBIGUOUS, requires_review = true.
- IMPORTANT — « la salle est OCCUPÉE / PRISE / RÉSERVÉE » (par une personne ou un événement : « salle occupée jeudi soir par Enzo ») = INDISPONIBILITÉ : intent = PARTIAL_CLOSURE (quelques heures) ou CLUB_CLOSURE (jour entier), person = qui prend la salle (Enzo, un tournoi…), avec date/heure annoncées. JAMAIS GENERAL_ANNOUNCEMENT ni IRRELEVANT_CHAT.
- Résolues les dates relatives (« ce soir », « demain », « samedi ») par rapport à la date/heure et au fuseau fournis pour chaque message. « ce soir » = le jour du message. Si l'interprétation du jour est ambiguë (début/fin de semaine), garde la date la plus probable ET mets requires_review = true.
- IMPORTANT : chaque message porte « jour » = son jour de la semaine réel, calculé par le système (ex. jour:"jeudi" pour le 2026-12-10). « jeudi » dans un message = LA date dont le jour est jeudi, pas le jour du message. Exemple : message du jeudi 2026-12-10 disant « salle occupée jeudi 20h » → date_start:2026-12-10 (le même jour), PAS 2026-12-09.
- IMPORTANT — date COMPLÈTE énoncée (jour + mois, ex. « SAMEDI 9 JANVIER ») : utilise CETTE date exactement, JAMAIS la date du message. Si le mois énoncé est antérieur au mois du message (janvier dans un message de décembre), l'année est l'ANNÉE SUIVANTE : « samedi 9 janvier » reçu le 2026-12-11 → date_start:2027-01-09.
- person = l'auteur du message pour un engagement l'auteur lui-même, sauf si le message parle explicitement d'une autre personne nommée.
- Blagues, sarcasme, réponses citées hors sujet, conversations sans rapport = IRRELEVANT_CHAT.
- Si tu ne peux pas trancher : intent = AMBIGUOUS, requires_review = true. Ne devine jamais une date ou une personne absente du message.
- confidence : élevé si c'est explicite et non ambigu ; mets requires_review = true si confidence < 0.7 ou si la date a été déduite d'une expression relative.

Exemples :
Message {id:1, auteur:"Pierre", date:"2026-12-08T18:20:00+01:00", texte:"Je viens ce soir vers 19h."}
→ [{"message_id":1,"intent":"ATTENDANCE_COMMITMENT","person":"Pierre","date_start":"2026-12-08","time_start":"19:00","time_end":null,"confidence":0.9,"requires_review":false,"reason":"Engagement explicite pour ce soir vers 19h"}]
Message {id:2, auteur:"Marie", date:"2026-12-08T18:22:00+01:00", texte:"Qui vient ce soir ?"}
→ [{"message_id":2,"intent":"ASKING_WHO_IS_COMING","person":null,"date_start":null,"time_start":null,"time_end":null,"confidence":0.95,"requires_review":false,"reason":"Question, pas un engagement"}]
Message {id:3, auteur:"Club", date:"2026-12-08T19:00:00+01:00", texte:"Le club sera fermé demain."}
→ [{"message_id":3,"intent":"CLUB_CLOSURE","person":null,"date_start":"2026-12-09","time_start":null,"time_end":null,"confidence":0.9,"requires_review":false,"reason":"Fermeture annoncée pour le lendemain"}]
Message {id:4, auteur:"Pierre", groupe:"joueurs", date:"2026-12-11T11:30:00+01:00", texte:"C est ouvert et dispo la salle entre midi et 14h ?"}
→ [{"message_id":4,"intent":"ASKING_WHO_IS_COMING","person":null,"date_start":null,"time_start":null,"time_end":null,"confidence":0.95,"requires_review":false,"reason":"Question sur la disponibilité de la salle, pas une fermeture annoncée"}]
Message {id:5, auteur:"Enzo", groupe:"annonces", date:"2026-12-11T18:44:00+01:00", jour:"vendredi", texte:"📊 Tournoi de la galette samedi 9 Janvier, à 14h"}
→ [{"message_id":5,"intent":"GENERAL_ANNOUNCEMENT","person":null,"date_start":"2027-01-09","time_start":"14:00","time_end":null,"confidence":0.9,"requires_review":false,"reason":"Tournoi annoncé le samedi 9 janvier : janvier < décembre, donc l'année suivante (2027-01-09)"}]"""

    /** One user-turn per batch: timestamped context first, then the messages. */
    fun batchUserPrompt(timezoneId: String, batch: List<ExtractionInput>): String = buildString {
        appendLine("Fuseau horaire du club : $timezoneId.")
        appendLine("Extrais un objet JSON par message. Messages :")
        appendLine(batch.joinToString(",\n") { it.asPromptJson() })
    }

    /** Max prompt chars for the messages part of one chunk (the token-overflow
     *  guard, 2026-12-11). Measured on the P30: the 8-message backlog chunk hit
     *  4617 input tokens (system + 8 user JSONs) against the model's 4096 cap,
     *  and the whole run died — the backlog STALLED ("Dernier run LLM : il y a
     *  1102 min"). ~2.7 chars/token on this French JSON, system prompt ~900
     *  tokens → 6000 chars ≈ 2200 user tokens ≈ 3100 total: the usual 8 short
     *  messages (~1 200 chars) stay in ONE chunk (batched speed the user
     *  ordered); a monster announcement can never overflow. */
    const val CHUNK_CHAR_BUDGET = 6000

    /** Hard cap on one message's text in the prompt (2026-12-11): a single
     *  long post (the galette tournament, ~2 000 chars) must not eat the whole
     *  chunk budget nor push a single-message rescue over 4096 tokens. The
     *  extractable core (dates, engagement) of club posts sits early; the tail
     *  is a "…" the model is told about. */
    const val MAX_TEXT_CHARS = 1200

    /**
     * Chunk = ≤ maxSize messages AND ≤ [CHUNK_CHAR_BUDGET] prompt chars
     * (the token-overflow guard). Pure (JVM-testable): prompt chars ≈ the
     * [ExtractionInput.asPromptJson] length of each message. A short-message
     * backlog stays in ONE chunk (batched speed the user ordered); a monster
     * announcement splits onto its own chunk and can never push the input
     * over the model's 4096-token cap.
     */
    fun chunksFor(batch: List<ExtractionInput>, maxSize: Int): List<List<ExtractionInput>> {
        val out = mutableListOf<List<ExtractionInput>>()
        var current = mutableListOf<ExtractionInput>()
        var chars = 0
        for (m in batch) {
            val c = m.asPromptJson().length
            if (current.isNotEmpty() && (current.size >= maxSize || chars + c > CHUNK_CHAR_BUDGET)) {
                out += current
                current = mutableListOf()
                chars = 0
            }
            current += m
            chars += c
        }
        if (current.isNotEmpty()) out += current
        return out
    }
}

/** One message to extract from. `id` is echoed back; `sentAtIso` anchors relative dates. */
data class ExtractionInput(
    val id: Long,
    val senderName: String?,
    val groupRole: String, // "ATTENDANCE" | "ANNOUNCEMENTS" — tells the model which group type
    val sentAtIso: String,
    val text: String,
) {
    /** Compact JSON per message — keep keys short to save tokens on a ~1B model later. */
    fun asPromptJson(): String {
        fun esc(s: String?) = s?.replace("\\", "\\\\")?.replace("\"", "\\\"")?.replace("\n", "\\n") ?: ""
        val role = if (groupRole == "ATTENDANCE") "joueurs" else "annonces"
        // Day name computed by the SYSTEM (2026-12-09, Enzo): the 1.7B/3B models
        // cannot derive a weekday from a date, and anchored « jeudi » to the
        // message's own day — every closure landed one day early. Hand them
        // the answer: jour:"jeudi".
        val jour = runCatching {
            java.time.LocalDate.parse(sentAtIso.take(10))
                .dayOfWeek.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.FRENCH)
                .lowercase()
        }.getOrDefault("")
        val cappedText = if (text.length > ExtractionPrompt.MAX_TEXT_CHARS)
            text.take(ExtractionPrompt.MAX_TEXT_CHARS) + "…(suite coupée)"
        else text
        return "{id:$id,auteur:\"${esc(senderName)}\",groupe:\"$role\",date:\"$sentAtIso\",jour:\"$jour\",texte:\"${esc(cappedText)}\"}"
    }
}
