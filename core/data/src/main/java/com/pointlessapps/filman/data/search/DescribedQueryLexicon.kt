package com.pointlessapps.filman.data.search

/**
 * Words of a described search ("świąteczna komedia") and the TMDB filter each one stands for.
 * TMDB has no free-text search over genres and themes, and its keywords are English only.
 *
 * One concept per line: `kind value: phrase, phrase`. Kinds: `genre` (movie genre id), `theme`
 * (TMDB keyword ids, any of them), `country`, `type`, `sort` and `skip` (filler words). Phrases have
 * no diacritics; each word is a prefix, which covers Polish inflection, unless it starts with `=`.
 *
 * The web client has the same text in describedQueryLexicon.js; a web test keeps the two equal.
 */
internal const val DESCRIBED_QUERY_LEXICON = """
genre 28: akcji, =akcja, =action
genre 12: przygod, adventur
genre 16: animowan, animac, animat, bajk, kreskowk, cartoon
genre 35: komedi, smieszn, zabawn, comed, funny
genre 80: krymina, crime
genre 99: dokument, documentar
genre 18: dramat, =drama, =dramas
genre 10751: rodzinn, familijn, family, dla dzieci, =kids, children
genre 14: fantasy, fantastyk
genre 36: historyczn, historical
genre 27: horror, straszn, scary
genre 10402: muzyczn, =music
genre 9648: tajemnic, zagadk, myster
genre 10749: romans, romant, milosn, =milosc, =milosci, romanc, =love
genre 878: sci fi, =scifi, =sf, science fiction, fantastyka naukow, fantastycznonaukow, fantastyczno naukow
genre 53: thriller, dreszczow
genre 10752: wojenn, =wojna, =wojnie, =wojny, =war
genre 37: western
theme 207317: swiateczn, =swieta, bozonarodzen, boze narodz, bozego narodz, bozym narodz, wigili, christmas, xmas
theme 3335: halloween
theme 9921: wielkanoc, easter
theme 160404: walentynk, valentine
theme 613: sylwest, nowy =rok, new year
theme 4379: podroz =w czas, time travel
theme 10854: petl czas, time loop
theme 12377|186565: zombi
theme 3133: wampir, vampir
theme 12564: wilkolak, werewol
theme 616: =wiedzma, =wiedzmy, =wiedzmach, czarownic, =witch, witches
theme 177912|2343: czarodziej, magiczn, =magia, =magii, =magic, magical, wizard
theme 162846: =duch, =duchy, =duchach, =ghost, ghosts
theme 3358: nawiedzon, haunted
theme 161261|2626: opetan, egzorcy, exorcis, possession
theme 10714: seryjn morderc, seryjnych morderc, seryjnym morderc, serial killer
theme 10051|15363: skok =na bank, =napad, =napady, =napadzie, napad =na bank, heist, bank robber
theme 10391|3149: mafi, gangst, mobster
theme 378: wiezien, prison, =jail
theme 9777: ucieczk =z wiezien, prison escape, prison break
theme 470: szpieg, =spy, =spies, espionage
theme 9715: superbohater, superhero
theme 12616: dinozaur, dinosaur
theme 15097: rekin, shark
theme 1299|161791: potwor, monster, kaiju
theme 12554: smok, dragon
theme 9951|14909|9738: kosmit, obcych, =alien, =aliens, =ufo
theme 9882|14626: kosmos, kosmiczn, =space, astronaut
theme 14544|803: robot, android
theme 310: sztuczn inteligen, artificial intelligence, =ai
theme 12190: cyberpunk
theme 4565: dystop, antyutop
theme 4458|12332: postapo, apokalip, apocaly, post apocaly, koniec swiata, koncu swiata, end =of =the world
theme 5096|10617: katastrof, kleska zywiol, kleski zywiol, disaster
theme 10349: przetrwan, survival
theme 1956: =ii wojn swiat, =2 wojn swiat, drug wojn swiat, world war =ii, world war =2, =wwii, =ww2
theme 2504: =i wojn swiat, =1 wojn swiat, pierwsz wojn swiat, world war =i, world war =1, =wwi, =ww1
theme 1739: holokaust, holocaust
theme 161257|41406: sredniowiecz, medieval, middle ages
theme 10466: rycerz, knight
theme 1462: samuraj, samurai
theme 779: sztuk walk, sztukach walk, martial arts, kung fu, karate
theme 12988: pirat, pirate
theme 1454|6956: skarb, treasure
theme 6075: sport
theme 13042: pilk nozn, pilce nozn, soccer
theme 209476: boks, boxing, boxer
theme 6496: koszykow, basketball
theme 10039|830: wyscig, racing, car race
theme 1918|18293: gotowan, kucharz, cooking, =chef
theme 15162: =pies, =psie, =psy, =psach, =psem, =psami, =dog, =dogs
theme 977: =kot, =kocie, =koty, =kotach, =kotem, =kotami, =cat, =cats
theme 2673: =kon, =koniu, =konie, =koniach, =koniem, =konmi, =horse, =horses
theme 18165: zwierze, animal
theme 6270: liceum, licealn, szkoln, high school
theme 296608|10683: nastolat, mlodziezow, teenag, coming =of age
theme 6054: przyjazn, friendship
theme 13027: slub, wesel, wedding
theme 9748: zemsta, zemscie, =zemsty, revenge
theme 1930: porwan, kidnap
theme 9672: =na faktach, prawdziw histori, prawdziwej histori, prawdziwych wydarzen, true story, true stories
theme 41645: =na podstawie gry, gry komputerow, video game
theme 5565: biografi, biograficzn, biograph, biopic
theme 4344: musical
theme 1691: taniec, tancu, taneczn, =dance, dancing
theme 703|155790: detektyw, detective
theme 6149: policj, policyjn, =police
theme 10909|33519: prawnik, prawnicz, sadow, lawyer, courtroom
theme 11612|13005: szpital, lekarz, medyczn, hospital, doctor
theme 6078: polityczn, polityk, politic
theme 2041: wysp, island
theme 339: =okret podwodn, =okrety podwodn, submarine
theme 7312: podroz samochod, road trip
theme 9755: parodi, parody
theme 9716: =stand =up, standup
theme 12339: slasher
theme 210024: =anime
theme 3205: basn, fairy tale
theme 7376: ksieznicz, princess
theme 12565: thriller psychologiczn, psychological thriller
theme 10410: spis, conspirac
theme 2157: haker, hacker
theme 2708|782: platn morderc, platny morderc, platnych morderc, hitman, assassin
theme 1262|159212: =gory, =gorach, wspinaczk, mountain, climbing
country PL: polsk, =polish
country US: amerykansk, american
country GB: brytyjsk, angielsk, british
country FR: francusk, french
country ES: hiszpansk, spanish
country IT: wlosk, italian
country DE: niemieck, german
country SE|NO|DK|FI|IS: skandynawsk, scandinavian, nordic
country SE: szwedzk, swedish
country NO: norwesk, norwegian
country DK: dunsk, danish
country CZ: czesk, czech
country RU: rosyjsk, russian
country TR: tureck, turkish
country JP: japonsk, japanese
country KR: koreansk, korean
country CN|HK: chinsk, chinese
country IN: indyjsk, indian, bollywood
type MOVIE: =film, =filmy, =filmow, =filmu, =filmie, =movie, =movies, =films
type TV: serial, =series, =show, =shows, =tv
sort RATING: najlepsz, =best, =top
sort NEWEST: =nowe, =nowy, =nowa, najnowsz, =new, newest, latest
skip -: =o, =i, =w, =we, =z, =ze, =na, =do, =dla, =od, =a, =an, =the, =of, =about, =with, =in, =for, =on, =and, =or, =lub, =jakis, =jakas, =jakies, =cos, =some, =something, =dobry, =dobra, =dobre, =good, opart, =based
"""
