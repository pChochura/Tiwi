package com.pointlessapps.filman.ui.details

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.plus
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalResources
import androidx.tv.material3.MaterialTheme
import com.pointlessapps.filman.core.ui.R
import com.pointlessapps.filman.data.local.ProgressManager.Companion.MARK_AS_WATCHED_PROGRESS_THRESHOLD
import com.pointlessapps.filman.data.model.FilterOption
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.ui.base.ContextMenuOption
import com.pointlessapps.filman.ui.components.sections.episodesRowSection
import com.pointlessapps.filman.ui.components.sections.errorSection
import com.pointlessapps.filman.ui.components.sections.movieDetailsSection
import com.pointlessapps.filman.ui.components.sections.moviesRowSection
import com.pointlessapps.filman.ui.components.sections.posterSection
import com.pointlessapps.filman.ui.components.sections.themeCardsSection
import com.pointlessapps.filman.ui.core.FocusRestorationState
import com.pointlessapps.filman.ui.core.LocalFocusRestorationState
import com.pointlessapps.filman.ui.core.SectionFocusRestorationId.CREW
import com.pointlessapps.filman.ui.core.SectionFocusRestorationId.Companion.moviesRowPrefix
import com.pointlessapps.filman.ui.core.SectionFocusRestorationId.EPISODES
import com.pointlessapps.filman.ui.core.SectionFocusRestorationId.FEATURED
import com.pointlessapps.filman.ui.theme.spacing
import java.util.Locale

private val POLISH_KEYWORD_LABELS =
    mapOf(
        387 to "Kalifornia",
        818 to "Na podstawie powieści",
        1585 to "Wąż",
        3986 to "Pająk",
        6149 to "Policja",
        9663 to "Kontynuacja",
        9882 to "Kosmos",
        1721 to "Walka",
        3289 to "Łotr",
        10051 to "Napad",
        11477 to "Antropomorfizacja",
        12670 to "Los Angeles, Kalifornia",
        13027 to "Ślub",
        156039 to "Stacja kosmiczna",
        157210 to "Wrobiony w przestępstwo",
        236159 to "Wrestling",
        278823 to "Animacja 3D",
        288816 to "Lekki ton",
        325832 to "Radosny",
        381930 to "Styl anime",
        9362 to "Sensei",
    )

private val POLISH_KEYWORD_NAME_LABELS =
    mapOf(
        "based on novel or book" to "Na podstawie powieści",
        "based on true story" to "Na podstawie prawdziwej historii",
        "based on comic" to "Na podstawie komiksu",
        "based on young adult novel" to "Na podstawie powieści młodzieżowej",
        "based on video game" to "Na podstawie gry wideo",
        "based on novel" to "Na podstawie powieści",
        "based on true events" to "Na podstawie prawdziwych wydarzeń",
        "sequel" to "Kontynuacja",
        "prequel" to "Prequel",
        "remake" to "Remake",
        "reboot" to "Reboot",
        "franchise" to "Seria filmowa",
        "spin off" to "Spin-off",
        "anime" to "Anime",
        "superhero" to "Superbohater",
        "revenge" to "Zemsta",
        "murder" to "Morderstwo",
        "friendship" to "Przyjaźń",
        "love" to "Miłość",
        "family" to "Rodzina",
        "kidnapping" to "Porwanie",
        "escape" to "Ucieczka",
        "survival" to "Przetrwanie",
        "betrayal" to "Zdrada",
        "conspiracy" to "Spisek",
        "investigation" to "Śledztwo",
        "detective" to "Detektyw",
        "police" to "Policja",
        "heist" to "Napad",
        "robbery" to "Rabunek",
        "gangster" to "Gangster",
        "mafia" to "Mafia",
        "prison" to "Więzienie",
        "war" to "Wojna",
        "world war ii" to "II wojna światowa",
        "world war i" to "I wojna światowa",
        "soldier" to "Żołnierz",
        "spy" to "Szpieg",
        "assassin" to "Zabójca",
        "hitman" to "Płatny zabójca",
        "space" to "Kosmos",
        "space travel" to "Podróże kosmiczne",
        "alien" to "Obcy",
        "alien invasion" to "Inwazja obcych",
        "time travel" to "Podróże w czasie",
        "robot" to "Robot",
        "artificial intelligence" to "Sztuczna inteligencja",
        "dystopia" to "Dystopia",
        "post-apocalyptic future" to "Postapokaliptyczna przyszłość",
        "apocalypse" to "Apokalipsa",
        "zombie" to "Zombie",
        "vampire" to "Wampir",
        "werewolf" to "Wilkołak",
        "witch" to "Czarownica",
        "ghost" to "Duch",
        "monster" to "Potwór",
        "demon" to "Demon",
        "haunted house" to "Nawiedzony dom",
        "magic" to "Magia",
        "wizard" to "Czarodziej",
        "dragon" to "Smok",
        "fairy tale" to "Baśń",
        "fantasy world" to "Świat fantasy",
        "high school" to "Liceum",
        "school" to "Szkoła",
        "teenager" to "Nastolatek",
        "coming of age" to "Dojrzewanie",
        "college" to "Uczelnia",
        "wedding" to "Ślub",
        "marriage" to "Małżeństwo",
        "divorce" to "Rozwód",
        "pregnancy" to "Ciąża",
        "father son relationship" to "Relacja ojca z synem",
        "father daughter relationship" to "Relacja ojca z córką",
        "mother daughter relationship" to "Relacja matki z córką",
        "mother son relationship" to "Relacja matki z synem",
        "siblings" to "Rodzeństwo",
        "brother brother relationship" to "Relacja braci",
        "sister sister relationship" to "Relacja sióstr",
        "friends" to "Przyjaciele",
        "best friend" to "Najlepszy przyjaciel",
        "romance" to "Romans",
        "love triangle" to "Trójkąt miłosny",
        "one night stand" to "Przygoda na jedną noc",
        "infidelity" to "Zdrada małżeńska",
        "dog" to "Pies",
        "cat" to "Kot",
        "animal" to "Zwierzę",
        "horse" to "Koń",
        "shark" to "Rekin",
        "bear" to "Niedźwiedź",
        "wolf" to "Wilk",
        "snake" to "Wąż",
        "spider" to "Pająk",
        "dinosaur" to "Dinozaur",
        "island" to "Wyspa",
        "jungle" to "Dżungla",
        "desert" to "Pustynia",
        "ocean" to "Ocean",
        "sea" to "Morze",
        "mountain" to "Góry",
        "forest" to "Las",
        "small town" to "Małe miasteczko",
        "new york city" to "Nowy Jork",
        "los angeles, california" to "Los Angeles, Kalifornia",
        "california" to "Kalifornia",
        "london, england" to "Londyn, Anglia",
        "paris, france" to "Paryż, Francja",
        "tokyo, japan" to "Tokio, Japonia",
        "japan" to "Japonia",
        "china" to "Chiny",
        "germany" to "Niemcy",
        "poland" to "Polska",
        "italy" to "Włochy",
        "france" to "Francja",
        "england" to "Anglia",
        "usa" to "USA",
        "christmas" to "Boże Narodzenie",
        "halloween" to "Halloween",
        "holiday" to "Wakacje",
        "road trip" to "Podróż samochodem",
        "journey" to "Podróż",
        "adventure" to "Przygoda",
        "treasure" to "Skarb",
        "treasure hunt" to "Poszukiwanie skarbu",
        "pirate" to "Pirat",
        "ship" to "Statek",
        "submarine" to "Łódź podwodna",
        "airplane" to "Samolot",
        "train" to "Pociąg",
        "car race" to "Wyścig samochodowy",
        "car chase" to "Pościg samochodowy",
        "racing" to "Wyścigi",
        "motorcycle" to "Motocykl",
        "sports" to "Sport",
        "boxing" to "Boks",
        "football" to "Piłka nożna",
        "american football" to "Futbol amerykański",
        "basketball" to "Koszykówka",
        "baseball" to "Baseball",
        "soccer" to "Piłka nożna",
        "wrestling" to "Wrestling",
        "martial arts" to "Sztuki walki",
        "kung fu" to "Kung-fu",
        "fight" to "Walka",
        "fighting" to "Walka",
        "sword fight" to "Walka na miecze",
        "samurai" to "Samuraj",
        "ninja" to "Ninja",
        "gladiator" to "Gladiator",
        "western" to "Western",
        "cowboy" to "Kowboj",
        "outlaw" to "Banita",
        "rebel" to "Buntownik",
        "rebellion" to "Bunt",
        "revolution" to "Rewolucja",
        "political" to "Polityka",
        "politics" to "Polityka",
        "president" to "Prezydent",
        "corruption" to "Korupcja",
        "crime" to "Zbrodnia",
        "serial killer" to "Seryjny morderca",
        "psychopath" to "Psychopata",
        "stalker" to "Stalker",
        "torture" to "Tortury",
        "violence" to "Przemoc",
        "gore" to "Brutalność",
        "blood" to "Krew",
        "gun" to "Broń palna",
        "explosion" to "Eksplozja",
        "bomb" to "Bomba",
        "terrorist" to "Terrorysta",
        "terrorism" to "Terroryzm",
        "hostage" to "Zakładnik",
        "kidnapped child" to "Porwane dziecko",
        "missing person" to "Zaginiona osoba",
        "amnesia" to "Amnezja",
        "memory" to "Pamięć",
        "dream" to "Sen",
        "nightmare" to "Koszmar",
        "psychological thriller" to "Thriller psychologiczny",
        "suspense" to "Napięcie",
        "mystery" to "Tajemnica",
        "secret" to "Sekret",
        "secret identity" to "Tajna tożsamość",
        "double life" to "Podwójne życie",
        "undercover" to "Pod przykrywką",
        "law" to "Prawo",
        "lawyer" to "Prawnik",
        "courtroom" to "Sala sądowa",
        "trial" to "Proces sądowy",
        "judge" to "Sędzia",
        "doctor" to "Lekarz",
        "hospital" to "Szpital",
        "disease" to "Choroba",
        "cancer" to "Rak",
        "death" to "Śmierć",
        "grief" to "Żałoba",
        "suicide" to "Samobójstwo",
        "depression" to "Depresja",
        "mental illness" to "Choroba psychiczna",
        "addiction" to "Uzależnienie",
        "alcoholism" to "Alkoholizm",
        "drug" to "Narkotyki",
        "drugs" to "Narkotyki",
        "drug dealer" to "Handlarz narkotyków",
        "money" to "Pieniądze",
        "wealth" to "Bogactwo",
        "poverty" to "Bieda",
        "business" to "Biznes",
        "office" to "Biuro",
        "work" to "Praca",
        "journalist" to "Dziennikarz",
        "writer" to "Pisarz",
        "artist" to "Artysta",
        "painter" to "Malarz",
        "musician" to "Muzyk",
        "music" to "Muzyka",
        "musical" to "Musical",
        "singer" to "Piosenkarz",
        "band" to "Zespół",
        "rock band" to "Zespół rockowy",
        "dance" to "Taniec",
        "dancer" to "Tancerz",
        "theater" to "Teatr",
        "film industry" to "Przemysł filmowy",
        "hollywood" to "Hollywood",
        "actor" to "Aktor",
        "actress" to "Aktorka",
        "biography" to "Biografia",
        "history" to "Historia",
        "historical" to "Historyczny",
        "period drama" to "Dramat kostiumowy",
        "ancient rome" to "Starożytny Rzym",
        "medieval" to "Średniowiecze",
        "middle ages" to "Średniowiecze",
        "king" to "Król",
        "queen" to "Królowa",
        "princess" to "Księżniczka",
        "prince" to "Książę",
        "royalty" to "Rodzina królewska",
        "castle" to "Zamek",
        "knight" to "Rycerz",
        "army" to "Armia",
        "navy" to "Marynarka wojenna",
        "military" to "Wojsko",
        "veteran" to "Weteran",
        "nazi" to "Naziści",
        "holocaust" to "Holokaust",
        "concentration camp" to "Obóz koncentracyjny",
        "cold war" to "Zimna wojna",
        "vietnam war" to "Wojna w Wietnamie",
        "civil war" to "Wojna domowa",
        "slavery" to "Niewolnictwo",
        "racism" to "Rasizm",
        "discrimination" to "Dyskryminacja",
        "feminism" to "Feminizm",
        "lgbt" to "LGBT",
        "gay" to "Gej",
        "lesbian" to "Lesbijka",
        "gay theme" to "Wątek LGBT",
        "coming out" to "Coming out",
        "comedy" to "Komedia",
        "black comedy" to "Czarna komedia",
        "dark comedy" to "Czarna komedia",
        "parody" to "Parodia",
        "satire" to "Satyra",
        "slapstick" to "Slapstick",
        "humor" to "Humor",
        "funny" to "Zabawny",
        "lighthearted" to "Lekki ton",
        "cheerful" to "Radosny",
        "feel good" to "Poprawiający humor",
        "heartwarming" to "Wzruszający",
        "tearjerker" to "Wyciskacz łez",
        "inspiring" to "Inspirujący",
        "dark" to "Mroczny",
        "violent" to "Brutalny",
        "suspenseful" to "Trzymający w napięciu",
        "atmospheric" to "Klimatyczny",
        "stylized" to "Stylizowany",
        "cult film" to "Film kultowy",
        "independent film" to "Kino niezależne",
        "low budget" to "Niski budżet",
        "short film" to "Krótki metraż",
        "documentary" to "Dokument",
        "animation" to "Animacja",
        "3d" to "Animacja 3D",
        "computer animation" to "Animacja komputerowa",
        "stop motion" to "Poklatkowa",
        "anthropomorphism" to "Antropomorfizacja",
        "talking animal" to "Gadające zwierzę",
        "toy" to "Zabawka",
        "talking toy" to "Gadająca zabawka",
        "superpower" to "Supermoc",
        "super power" to "Supermoc",
        "supervillain" to "Superzłoczyńca",
        "villain" to "Łotr",
        "hero" to "Bohater",
        "antihero" to "Antybohater",
        "chosen one" to "Wybraniec",
        "prophecy" to "Przepowiednia",
        "mythology" to "Mitologia",
        "greek mythology" to "Mitologia grecka",
        "god" to "Bóg",
        "religion" to "Religia",
        "christianity" to "Chrześcijaństwo",
        "priest" to "Ksiądz",
        "nun" to "Zakonnica",
        "church" to "Kościół",
        "exorcism" to "Egzorcyzm",
        "cult" to "Sekta",
        "occult" to "Okultyzm",
        "satan" to "Szatan",
        "devil" to "Diabeł",
        "hell" to "Piekło",
        "heaven" to "Niebo",
        "angel" to "Anioł",
        "afterlife" to "Życie pozagrobowe",
        "reincarnation" to "Reinkarnacja",
        "parallel world" to "Świat równoległy",
        "alternate reality" to "Alternatywna rzeczywistość",
        "alternate history" to "Alternatywna historia",
        "virtual reality" to "Rzeczywistość wirtualna",
        "video game" to "Gra wideo",
        "computer" to "Komputer",
        "hacker" to "Haker",
        "internet" to "Internet",
        "social media" to "Media społecznościowe",
        "technology" to "Technologia",
        "science" to "Nauka",
        "scientist" to "Naukowiec",
        "experiment" to "Eksperyment",
        "mad scientist" to "Szalony naukowiec",
        "genetic engineering" to "Inżynieria genetyczna",
        "clone" to "Klon",
        "mutant" to "Mutant",
        "space station" to "Stacja kosmiczna",
        "space opera" to "Space opera",
        "astronaut" to "Astronauta",
        "planet" to "Planeta",
        "mars" to "Mars",
        "moon" to "Księżyc",
        "sun" to "Słońce",
        "earth" to "Ziemia",
        "future" to "Przyszłość",
        "near future" to "Bliska przyszłość",
        "distant future" to "Odległa przyszłość",
        "futuristic" to "Futurystyczny",
        "cyberpunk" to "Cyberpunk",
        "steampunk" to "Steampunk",
        "neo-noir" to "Neo-noir",
        "film noir" to "Film noir",
        "noir" to "Noir",
        "teacher" to "Nauczyciel",
        "student" to "Uczeń",
        "student teacher relationship" to "Relacja uczeń–nauczyciel",
        "bullying" to "Bullying",
        "orphan" to "Sierota",
        "adoption" to "Adopcja",
        "child" to "Dziecko",
        "child abuse" to "Przemoc wobec dzieci",
        "domestic violence" to "Przemoc domowa",
        "rape" to "Gwałt",
        "sex" to "Seks",
        "nudity" to "Nagość",
        "sexuality" to "Seksualność",
        "erotic" to "Erotyka",
        "seduction" to "Uwodzenie",
        "affair" to "Romans",
        "jealousy" to "Zazdrość",
        "obsession" to "Obsesja",
        "loneliness" to "Samotność",
        "identity" to "Tożsamość",
        "self-discovery" to "Odkrywanie siebie",
        "redemption" to "Odkupienie",
        "sacrifice" to "Poświęcenie",
        "loyalty" to "Lojalność",
        "honor" to "Honor",
        "justice" to "Sprawiedliwość",
        "vigilante" to "Samozwańczy mściciel",
        "revenge plot" to "Plan zemsty",
        "framed for murder" to "Wrobiony w morderstwo",
        "framed for a crime" to "Wrobiony w przestępstwo",
        "wrongful conviction" to "Niesłuszny wyrok",
        "escape from prison" to "Ucieczka z więzienia",
        "prison escape" to "Ucieczka z więzienia",
        "chase" to "Pościg",
        "manhunt" to "Obława",
        "fugitive" to "Uciekinier",
        "on the run" to "W ucieczce",
        "bank robbery" to "Napad na bank",
        "thief" to "Złodziej",
        "con artist" to "Oszust",
        "scam" to "Oszustwo",
        "gambling" to "Hazard",
        "casino" to "Kasyno",
        "las vegas" to "Las Vegas",
        "poker" to "Poker",
        "cooking" to "Gotowanie",
        "chef" to "Szef kuchni",
        "restaurant" to "Restauracja",
        "food" to "Jedzenie",
        "party" to "Impreza",
        "bar" to "Bar",
        "nightclub" to "Klub nocny",
        "summer" to "Lato",
        "winter" to "Zima",
        "snow" to "Śnieg",
        "rain" to "Deszcz",
        "storm" to "Burza",
        "natural disaster" to "Katastrofa naturalna",
        "earthquake" to "Trzęsienie ziemi",
        "flood" to "Powódź",
        "fire" to "Pożar",
        "disaster" to "Katastrofa",
        "plane crash" to "Katastrofa lotnicza",
        "shipwreck" to "Rozbicie statku",
        "stranded" to "Rozbitek",
        "wilderness" to "Dzicz",
        "camping" to "Biwak",
        "hunting" to "Polowanie",
        "fishing" to "Wędkarstwo",
        "farm" to "Farma",
        "rural" to "Wieś",
        "city" to "Miasto",
        "urban" to "Miejski",
        "suburbia" to "Przedmieścia",
        "apartment" to "Mieszkanie",
        "house" to "Dom",
        "neighbor" to "Sąsiad",
        "roommate" to "Współlokator",
        "boarding school" to "Szkoła z internatem",
        "summer camp" to "Obóz letni",
        "sleepover" to "Nocowanie u kolegi",
        "slasher" to "Slasher",
        "splatter" to "Splatter",
        "creature feature" to "Film o potworach",
        "found footage" to "Found footage",
        "supernatural" to "Zjawiska nadprzyrodzone",
        "paranormal" to "Zjawiska paranormalne",
        "possession" to "Opętanie",
        "curse" to "Klątwa",
        "evil" to "Zło",
        "evil child" to "Zło w dziecku",
        "doll" to "Lalka",
        "clown" to "Klaun",
        "mask" to "Maska",
        "body horror" to "Body horror",
        "gothic" to "Gotyk",
        "tragedy" to "Tragedia",
        "melodrama" to "Melodramat",
        "drama" to "Dramat",
        "sensei" to "Sensei",
        "anime style" to "Styl anime",
        "based on manga" to "Na podstawie mangi",
        "based on tv series" to "Na podstawie serialu",
        "based on cartoon" to "Na podstawie kreskówki",
        "based on play or musical" to "Na podstawie sztuki lub musicalu",
        "based on a true story" to "Na podstawie prawdziwej historii",
        "based on memoir or autobiography" to "Na podstawie wspomnień lub autobiografii",
        "based on short story" to "Na podstawie opowiadania",
        "based on children's book" to "Na podstawie książki dla dzieci",
        "woman director" to "Reżyserka",
        "female protagonist" to "Główna bohaterka",
        "strong female lead" to "Silna bohaterka",
        "duringcreditsstinger" to "Scena w trakcie napisów",
        "aftercreditsstinger" to "Scena po napisach",
        "post-credits scene" to "Scena po napisach",
        "mid-credits scene" to "Scena w trakcie napisów",
        "marvel cinematic universe (mcu)" to "Filmowe Uniwersum Marvela",
        "dc extended universe (dceu)" to "Rozszerzone Uniwersum DC",
        "marvel comics" to "Komiksy Marvela",
        "dc comics" to "Komiksy DC",
        "superhero team" to "Drużyna superbohaterów",
        "team" to "Drużyna",
        "teamwork" to "Praca zespołowa",
        "group of friends" to "Grupa przyjaciół",
        "reunion" to "Zjazd",
        "nostalgia" to "Nostalgia",
        "1980s" to "Lata 80.",
        "1970s" to "Lata 70.",
        "1990s" to "Lata 90.",
        "1960s" to "Lata 60.",
        "1950s" to "Lata 50.",
        "1940s" to "Lata 40.",
        "1930s" to "Lata 30.",
        "1920s" to "Lata 20.",
        "19th century" to "XIX wiek",
        "20th century" to "XX wiek",
        "21st century" to "XXI wiek",
        "18th century" to "XVIII wiek",
        "17th century" to "XVII wiek",
        "victorian era" to "Epoka wiktoriańska",
        "edo period" to "Okres Edo",
    )

private fun sentenceCaseKeywordName(name: String): String {
    val locale = Locale.getDefault()
    val trimmed = name.trim()
    if (trimmed.isEmpty()) return ""
    val lower = trimmed.lowercase(locale)
    val result = lower.replaceFirstChar { char ->
        if (char.isLowerCase()) char.titlecase(locale) else char.toString()
    }
    return Regex("\\b3d\\b", RegexOption.IGNORE_CASE).replace(result, "3D")
}

private fun localizeKeywordName(id: Int, name: String): String {
    val isPolish = Locale.getDefault().language.startsWith("pl")
    val label =
        if (isPolish) {
            POLISH_KEYWORD_LABELS[id]
                ?: POLISH_KEYWORD_NAME_LABELS[name.trim().lowercase(Locale.ROOT)]
                ?: name
        } else {
            name
        }
    return sentenceCaseKeywordName(label)
}

@Composable
internal fun MovieDetailsContent(
    state: MovieDetailsState,
    listState: LazyGridState,
    contentFocusRequester: FocusRequester,
    paddingValues: PaddingValues,
    onMovieClicked: (sectionPrefix: String, movie: MovieItem) -> Unit,
    onWatchClicked: (sectionPrefix: String, url: String) -> Unit,
    onWatchTrailerClicked: (String) -> Unit,
    onPlayItem: (sectionPrefix: String, url: String) -> Unit,
    onActorClicked: (sectionPrefix: String, url: String) -> Unit,
    onThemeClicked: (FilterOption) -> Unit,
    onOpenContextMenu: (MovieItem, Set<ContextMenuOption>, Boolean) -> Unit,
    focusRestorationState: FocusRestorationState,
    onRefresh: () -> Unit,
) {
    val resources = LocalResources.current
    val progressMapState = rememberUpdatedState(state.shared.progressMap)

    CompositionLocalProvider(LocalFocusRestorationState provides focusRestorationState) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(5),
            state = listState,
            contentPadding =
                PaddingValues(horizontal = MaterialTheme.spacing.extraLarge)
                    .plus(PaddingValues(bottom = MaterialTheme.spacing.extraLarge)),
            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.large),
            modifier =
                Modifier
                    .fillMaxSize()
                    .then(
                        if (state.errorMessage != null || state.mediaDetails == null) {
                            Modifier.focusRequester(contentFocusRequester)
                        } else {
                            Modifier
                        },
                    ),
        ) {
            errorSection(
                errorMessage = state.errorMessage,
                paddingValues = PaddingValues(),
                onRefresh = onRefresh,
            )

            if (state.errorMessage != null) return@LazyVerticalGrid

            val watchButtonText =
                when (val btnState = state.watchButtonState) {
                    is WatchButtonState.Default -> {
                        resources.getString(R.string.details_watch_now)
                    }

                    is WatchButtonState.Unavailable -> {
                        resources.getString(R.string.details_unavailable)
                    }

                    is WatchButtonState.Loading -> {
                        resources.getString(R.string.common_loading)
                    }

                    is WatchButtonState.WatchAgain -> {
                        resources.getString(R.string.details_watch_again)
                    }

                    is WatchButtonState.Continue -> {
                        resources.getString(R.string.details_continue)
                    }

                    is WatchButtonState.WatchNextEpisode -> {
                        resources.getString(
                            R.string.details_watch_next_episode,
                            btnState.season,
                            btnState.episode,
                        )
                    }

                    is WatchButtonState.ContinueEpisode -> {
                        resources.getString(
                            R.string.details_continue_episode,
                            btnState.season,
                            btnState.episode,
                        )
                    }
                }

            posterSection(
                detailedMedia = state.mediaDetails,
                watchButtonText = watchButtonText,
                isWatchButtonEnabled = state.watchButtonState !is WatchButtonState.Unavailable &&
                        state.watchButtonState !is WatchButtonState.Loading,
                watchButtonFocusRequester = contentFocusRequester,
                trailerUrl = state.trailerUrl,
                onWatchClicked = {
                    val prefix = "${FEATURED.prefix}watch_button"
                    onWatchClicked(prefix, state.watchButtonState.url)
                },
                onWatchTrailerClicked = onWatchTrailerClicked,
                onMoreOptionsClicked = {
                    state.mediaDetails?.baseItem?.let { item ->
                        val isWatched = (state.shared.progressMap[item.url]
                            ?: 0f) >= MARK_AS_WATCHED_PROGRESS_THRESHOLD
                        val watchOption = if (isWatched) {
                            ContextMenuOption.MARK_AS_NOT_WATCHED
                        } else {
                            ContextMenuOption.MARK_AS_WATCHED
                        }
                        val isTvShow = item.isTvShow || item.seasons != null
                        val options = buildSet {
                            add(watchOption)
                            add(ContextMenuOption.FAVORITES)
                            add(ContextMenuOption.WATCHLIST)
                            if (!isTvShow) {
                                add(ContextMenuOption.WATCH_ON_YOUTUBE)
                            }
                        }
                        // The more options button goes straight to the full menu
                        onOpenContextMenu(item, options, false)
                    }
                },
                paddingValues = paddingValues,
            )

            val openStandardContextMenu: (MovieItem) -> Unit = { movieItem ->
                val isWatched =
                    (state.shared.progressMap[movieItem.url]
                        ?: 0f) >= MARK_AS_WATCHED_PROGRESS_THRESHOLD
                val watchOption =
                    if (isWatched) {
                        ContextMenuOption.MARK_AS_NOT_WATCHED
                    } else {
                        ContextMenuOption.MARK_AS_WATCHED
                    }
                onOpenContextMenu(
                    movieItem,
                    setOf(
                        watchOption,
                        ContextMenuOption.FAVORITES,
                        ContextMenuOption.WATCHLIST,
                    ),
                    true,
                )
            }

            val seasons = state.mediaDetails?.baseItem?.seasons.orEmpty()
            seasons.forEachIndexed { index, season ->
                episodesRowSection(
                    title = resources.getString(
                        R.string.details_season_number,
                        index + 1,
                    ),
                    items = state.getSeasonEpisodes(season, index),
                    onItemClicked = {
                        val prefix = "${EPISODES.prefix}${
                            resources.getString(
                                R.string.details_season_number,
                                index + 1,
                            )
                        }"
                        onPlayItem(prefix, it.url)
                    },
                    onItemLongClicked = { item ->
                        val isWatched =
                            (
                                    state.shared.progressMap[item.url]
                                        ?: 0f
                                    ) >= MARK_AS_WATCHED_PROGRESS_THRESHOLD
                        val watchOptions =
                            if (isWatched) {
                                setOf(ContextMenuOption.MARK_AS_NOT_WATCHED)
                            } else {
                                setOf(
                                    ContextMenuOption.MARK_AS_WATCHED,
                                    ContextMenuOption.MARK_PREVIOUS_AS_WATCHED,
                                )
                            }
                        onOpenContextMenu(
                            MovieItem(
                                url = item.url,
                                titlePl = item.titlePl,
                                posterUrl =
                                    state.mediaDetails
                                        ?.baseItem
                                        ?.posterUrl
                                        .orEmpty(),
                                seriesUrl =
                                    state.mediaDetails
                                        ?.baseItem
                                        ?.url
                                        .orEmpty(),
                                seasonNumber = item.season,
                                episodeNumber = item.episode,
                                nextEpisodeUrl = item.nextEpisodeUrl,
                            ),
                            watchOptions,
                            true,
                        )
                    },
                )
            }

            val collectionMovies = state.mediaDetails?.collectionMovies.orEmpty()
            if (collectionMovies.size > 1) {
                val collectionTitle = resources.getString(R.string.details_collection)
                moviesRowSection(
                    title = collectionTitle,
                    items = collectionMovies,
                    onItemClicked = { onMovieClicked(moviesRowPrefix(collectionTitle), it) },
                    onItemLongClicked = openStandardContextMenu,
                    progressProvider = { progressMapState.value },
                )
            }

            if (state.mediaDetails?.actors?.isNotEmpty() == true) {
                movieDetailsSection(
                    detailedMedia = state.mediaDetails,
                    onActorClicked = { title, actor ->
                        val prefix = "${CREW.prefix}$title"
                        onActorClicked(prefix, actor.url)
                    },
                )
            }

            if (state.tmdbRecommendations.isNotEmpty()) {
                val recommendedTitle = resources.getString(R.string.details_recommended)
                moviesRowSection(
                    title = recommendedTitle,
                    items = state.tmdbRecommendations,
                    onItemClicked = { onMovieClicked(moviesRowPrefix(recommendedTitle), it) },
                    onItemLongClicked = openStandardContextMenu,
                    progressProvider = { progressMapState.value },
                )
            }

            val similarMovies = state.mediaDetails?.similarMovies.orEmpty()
            if (similarMovies.isNotEmpty()) {
                val similarTitle = resources.getString(R.string.details_similar)
                moviesRowSection(
                    title = similarTitle,
                    items = similarMovies,
                    onItemClicked = { onMovieClicked(moviesRowPrefix(similarTitle), it) },
                    onItemLongClicked = openStandardContextMenu,
                    progressProvider = { progressMapState.value },
                )
            }

            val themes =
                state.mediaDetails?.tags.orEmpty()
                    .mapNotNull { tag ->
                        val keywordId = tag.url.toIntOrNull()
                        if (keywordId != null) {
                            FilterOption(
                                id = keywordId.toString(),
                                label = localizeKeywordName(keywordId, tag.name),
                            )
                        } else {
                            null
                        }
                    }
            if (themes.isNotEmpty()) {
                themeCardsSection(
                    title = resources.getString(R.string.details_themes),
                    themes = themes,
                    onThemeClicked = onThemeClicked,
                )
            }
        }
    }
}
