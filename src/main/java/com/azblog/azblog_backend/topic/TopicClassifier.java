package com.azblog.azblog_backend.topic;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Deterministic rule-based classifier mapping raw tags, titles, text, and author hints
 * onto the curated canonical Azerbaijani topic taxonomy.
 */
@Component
public class TopicClassifier {

    private static final int BODY_SAMPLE_LIMIT = 1500;
    private static final int MAX_BODY_CONTRIBUTION = 3;
    private static final int MIN_PRIMARY_SCORE = 3;
    private static final int MIN_SECONDARY_SCORE = 4;
    private static final int MAX_TOPICS_PER_POST = 3;
    private static final Pattern NON_ALNUM = Pattern.compile("[^a-z0-9]+");

    private static final List<TopicRule> RULES = List.of(
            new TopicRule("siyaset", 10,
                    List.of("daxili siyaset", "siyaset", "demokratiya", "muxalifet", "etiraz", "prezident",
                            "siyasi teqib", "ictimai palata", "election", "parliament", "voting",
                            "authoritarian", "state repression", "political", "geopolitics", "diplomacy",
                            "revan", "sulh", "peace", "dunya", "xarici xeber", "ozbasinaliq", "advocacy"),
                    List.of("siyaset", "siyasi", "secki", "parlament", "muxalifet", "iqtidar", "prezident",
                            "hukumet", "hokumet", "demokratiya", "avtokrat", "repressiya", "nazir", "deputat",
                            "belediyye", "belediyy", "etiraz", "mitinq", "aksiya", "sulh", "diplomat",
                            "pasinyan", "ermeni", "qarabag", "munaqise", "konstitusiya", "sanksiya", "dovlet"),
                    List.of("siyasi arasdirma")
            ),
            new TopicRule("cemiyyet", 20,
                    List.of("cemiyyet", "din", "islam", "religion", "gencler", "human rights", "civil society",
                            "vetendas cemiyyeti", "qadin", "gender", "sosial", "kriminal", "cinayet",
                            "modernization", "demografiya", "meiset"),
                    List.of("cemiyyet", "ictimai", "sosial", "insan", "huquq", "vetendas", "qadin", "genc",
                            "aile", "din", "dini", "islam", "hicab", "dindar", "mescid", "meiset",
                            "zorakiliq", "demoqraf", "ehali", "yoxsulluq", "kasib", "sehiyye", "ekologiya",
                            "baki", "seher", "kend"),
                    List.of("dini arasdirma")
            ),
            new TopicRule("iqtisadiyyat", 30,
                    List.of("iqtisadiyyat", "economy", "economic", "budget", "budce", "remittances",
                            "oil and gas", "revenues", "globalization", "world trade", "wto", "development",
                            "iqtisadi bohran", "sahibkarliq", "inflyasiya", "bank"),
                    List.of("iqtisad", "budce", "vergi", "bank", "kredit", "investisiya", "ticaret", "ixrac",
                            "idxal", "neft", "qaz", "manat", "inflyasiya", "maas", "pensiya", "sahibkar",
                            "reqabet", "barat", "gelir", "xerc", "bazar", "qiymet", "iqtisadi"),
                    List.of("iqtisadi qrup")
            ),
            new TopicRule("tarix", 40,
                    List.of("tarix", "tarixi abideler", "ssri", "sovet", "kechmis", "archive", "history",
                            "historical", "cumhuriyyet", "imperiya", "car"),
                    List.of("tarix", "sovet", "ssri", "cumhuriyyet", "imperiya", "inqilab", "muharibe",
                            "arxitektura", "abide", "vezirov", "elcibey", "resulzade", "stalin", "lenin",
                            "bolsevik", "esr", "qerine", "kecmis", "xatire", "arxiv"),
                    List.of("tarix arasdirma")
            ),
            new TopicRule("edebiyyat", 50,
                    List.of("edebiyyat", "seirler", "seir", "kitablar", "kitab", "edebi tenqid",
                            "en yeni edebiyyat", "tercume", "tercumeler", "azerbaycan edebiyyati",
                            "roman", "hekaye", "seymur baycan", "rafiq tagi", "gunel movlud", "rasim qaraca",
                            "celil cavansir", "sahile ibrahimova", "dilqem ehmed", "qan turali", "orxan fikretoglu"),
                    List.of("edebiyyat", "edebi", "seir", "sair", "yazici", "roman", "hekaye", "povest",
                            "kitab", "nesr", "poeziya", "tenqid", "oxucu", "nesriyyat", "tercume",
                            "dostoyevski", "kafka", "orvell", "markes", "ekzupperi", "cavid", "sabir",
                            "axundov", "nesimi", "fizuli", "vaqif"),
                    List.of()
            ),
            new TopicRule("medeniyyet", 60,
                    List.of("medeniyyet", "azerbaycanca", "dil", "incsenet", "teatr", "ressam", "memarliq",
                            "culture", "heritage", "art"),
                    List.of("medeniyyet", "medeni", "dilimiz", "ana dili", "teatr", "tamasaci", "sergi",
                            "ressam", "heykel", "memar", "muzey", "folklor", "novruz", "enene",
                            "irsimiz", "senet"),
                    List.of()
            ),
            new TopicRule("kino-musiqi", 70,
                    List.of("kino", "film", "cinema", "mugam", "musiqi", "music", "jazz", "rock", "opera"),
                    List.of("kino", "film", "rejissor", "aktyor", "ssenari", "festival", "oskar", "cannes",
                            "musiqi", "mugam", "bestekar", "mahn", "albom", "konsert", "caz", "rok", "opera",
                            "klip", "orkestr", "tar", "kamanca"),
                    List.of()
            ),
            new TopicRule("felsefe", 80,
                    List.of("felsefe", "philosophy", "epistemologiya", "etika", "marx", "weber", "adorno",
                            "spengler", "fromm", "modernity", "ideologiya", "sol"),
                    List.of("felsef", "epistemolog", "etika", "exlaq", "varliq", "süur", "suur", "mentiq",
                            "idrak", "azadliq", "modernizm", "postmodern", "kant", "hegel", "nitse",
                            "marks", "veber", "adorno", "fromm", "spenqler", "sartr", "kamyu", "platon", "aristotel"),
                    List.of("felsefe arasdirma")
            ),
            new TopicRule("tehsil", 90,
                    List.of("elm ve tehsil", "tehsil", "universitet", "telebeler", "mekteb", "education",
                            "akademiya", "elm"),
                    List.of("tehsil", "universitet", "telebe", "mekteb", "muellim", "derslik", "imtahan",
                            "boloniya", "teqaud", "dissertasiya", "akademi", "pedaqoq", "təhsil", "elm"),
                    List.of()
            ),
            new TopicRule("media", 100,
                    List.of("metbuat", "azerbaycan metbuati", "qezetler", "podkast", "podkastlar",
                            "edebiyyat podkasti", "bloq", "blogger", "bloqosphera", "bloqosefera", "bloqo",
                            "azadliq radiosu", "ekinci", "journalism", "media"),
                    List.of("metbuat", "qezet", "jurnalist", "media", "televiziya", "kanal", "radio",
                            "podkast", "bloq", "redaksiya", "xeber", "sensasiya", "yayim", "efir",
                            "jurnal", "senzura", "trol"),
                    List.of()
            ),
            new TopicRule("texnologiya", 110,
                    List.of("texnologiya", "internet", "sosial sebeke", "facebook", "twitter", "game",
                            "proqramlasdirma", "kod", "software", "digital", "texno"),
                    List.of("texnologiya", "internet", "proqram", "kod", "komputer", "telefon", "mobil",
                            "sayt", "veb", "sosial sebeke", "fecebook", "facebook", "google", "oyun",
                            "sunii", "algoritm", "server", "rəqəmsal", "reqemsal", "kiber"),
                    List.of()
            ),
            new TopicRule("fotoqrafiya", 120,
                    List.of("fotoqrafiya", "photo", "photography", "fotoreportaj", "foto"),
                    List.of("fotoqraf", "fotoreportaj", "fotoesse", "kamera", "obyektiv", "kadr", "sekil",
                            "portret", "foto"),
                    List.of()
            ),
            new TopicRule("ferdi-esse", 130,
                    List.of("esse", "ferdi esse", "gundelik", "qeydler", "fikir", "xatire"),
                    List.of("esse", "gundelik", "qeyd", "dusunce", "musahide", "teessurat"),
                    List.of()
            )
    );

    /**
     * Normalizes Azerbaijani text to lowercase ASCII, matching PostgreSQL {@code az_normalize(TEXT)}.
     */
    public static String azNormalize(String input) {
        if (input == null || input.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder(input.length());
        for (int i = 0; i < input.length(); i++) {
            char ch = input.charAt(i);
            char mapped = switch (ch) {
                case 'Ə', 'ə' -> 'e';
                case 'Ğ', 'ğ' -> 'g';
                case 'İ', 'ı', 'I' -> 'i';
                case 'Ö', 'ö' -> 'o';
                case 'Ü', 'ü' -> 'u';
                case 'Ş', 'ş' -> 's';
                case 'Ç', 'ç' -> 'c';
                default -> Character.toLowerCase(ch);
            };
            sb.append(mapped);
        }
        return sb.toString();
    }

    public List<String> classify(String title,
                                 List<String> rawTags,
                                 String excerpt,
                                 String rawText,
                                 String authorName) {
        String normTitle = azNormalize(title);
        List<String> titleTokens = tokenize(normTitle);

        StringBuilder bodySample = new StringBuilder();
        if (excerpt != null && !excerpt.isBlank()) {
            bodySample.append(excerpt).append(' ');
        }
        if (rawText != null && !rawText.isBlank()) {
            bodySample.append(rawText, 0, Math.min(rawText.length(), BODY_SAMPLE_LIMIT));
        }
        String normBody = azNormalize(bodySample.toString());
        List<String> bodyTokens = tokenize(normBody);

        List<String> normTags = new ArrayList<>();
        if (rawTags != null) {
            for (String tag : rawTags) {
                String n = azNormalize(tag).trim();
                if (!n.isEmpty() && !isNoiseTag(n)) {
                    normTags.add(n);
                }
            }
        }

        String normAuthor = azNormalize(authorName);

        Map<String, Integer> scores = new LinkedHashMap<>();
        Map<String, Integer> orderMap = new LinkedHashMap<>();

        for (TopicRule rule : RULES) {
            orderMap.put(rule.slug(), rule.displayOrder());
            int score = 0;

            // 1. Raw tag matches (+4 per distinct matching tag rule)
            Set<String> matchedTagKeywords = new LinkedHashSet<>();
            for (String tag : normTags) {
                List<String> tagTokens = tokenize(tag);
                for (String kw : rule.tagKeywords()) {
                    if (matchedTagKeywords.contains(kw)) {
                        continue;
                    }
                    if (matchesPhraseOrStem(tag, tagTokens, kw)) {
                        matchedTagKeywords.add(kw);
                        score += 4;
                    }
                }
            }

            // 2. Title matches (+3 per distinct matched stem/phrase)
            for (String stem : rule.textStems()) {
                String normStem = azNormalize(stem);
                if (matchesPhraseOrStem(normTitle, titleTokens, normStem)) {
                    score += 3;
                }
            }

            // 3. Body/excerpt matches (+1 per distinct matched stem/phrase, capped at +3)
            int bodyHits = 0;
            for (String stem : rule.textStems()) {
                if (bodyHits >= MAX_BODY_CONTRIBUTION) {
                    break;
                }
                String normStem = azNormalize(stem);
                if (matchesPhraseOrStem(normBody, bodyTokens, normStem)) {
                    bodyHits++;
                }
            }
            score += bodyHits;

            // 4. Author/group hint (+4)
            if (!normAuthor.isEmpty()) {
                for (String hint : rule.authorHints()) {
                    if (normAuthor.contains(hint)) {
                        score += 4;
                        break;
                    }
                }
            }

            if (score > 0) {
                scores.put(rule.slug(), score);
            }
        }

        List<Map.Entry<String, Integer>> ranked = scores.entrySet().stream()
                .filter(e -> e.getValue() >= MIN_PRIMARY_SCORE)
                .sorted(Comparator
                        .<Map.Entry<String, Integer>>comparingInt(Map.Entry::getValue).reversed()
                        .thenComparingInt(e -> orderMap.getOrDefault(e.getKey(), 999)))
                .toList();

        if (ranked.isEmpty()) {
            return List.of("ferdi-esse");
        }

        int topScore = ranked.get(0).getValue();
        List<String> selected = new ArrayList<>();
        for (Map.Entry<String, Integer> entry : ranked) {
            if (selected.isEmpty()) {
                selected.add(entry.getKey());
            } else if (selected.size() < MAX_TOPICS_PER_POST
                    && entry.getValue() >= MIN_SECONDARY_SCORE
                    && entry.getValue() * 2 >= topScore) {
                selected.add(entry.getKey());
            }
        }
        return selected;
    }

    private boolean isNoiseTag(String normTag) {
        return normTag.equals("azerbaycan")
                || normTag.equals("azerbaijan")
                || normTag.equals("newslatter(az)")
                || normTag.equals("newsletter(az)")
                || normTag.equals("butun yazilar")
                || normTag.equals("in english")
                || normTag.equals("arasdirma")
                || normTag.equals("infoqrafika");
    }

    private boolean matchesPhraseOrStem(String normalizedText, List<String> tokens, String needle) {
        if (normalizedText.isEmpty() || needle.isEmpty()) {
            return false;
        }
        if (needle.indexOf(' ') >= 0) {
            return normalizedText.contains(needle);
        }
        for (String token : tokens) {
            if (token.startsWith(needle)) {
                return true;
            }
        }
        return false;
    }

    private List<String> tokenize(String normalizedText) {
        if (normalizedText == null || normalizedText.isEmpty()) {
            return List.of();
        }
        String[] parts = NON_ALNUM.split(normalizedText);
        List<String> tokens = new ArrayList<>(parts.length);
        for (String part : parts) {
            if (!part.isEmpty()) {
                tokens.add(part);
            }
        }
        return tokens;
    }

    private record TopicRule(
            String slug,
            int displayOrder,
            List<String> tagKeywords,
            List<String> textStems,
            List<String> authorHints
    ) {
    }
}
