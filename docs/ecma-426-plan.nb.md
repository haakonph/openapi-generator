# ECMA-426 i OpenAPI Generator

Målet er å kunne klikke på et generert navn og finne riktig sted i den opprinnelige OpenAPI-filen. Løsningen skal fungere for alle innebygde generatorer, også dokumentasjon, servere og generatorer som skriver nye spesifikasjoner. Planen tar utgangspunkt i [haakonph/openapi-generator på master](https://github.com/haakonph/openapi-generator/tree/master).

## Hva brukeren skal få

Med det foreslåtte flagget `--source-map` skal for eksempel `Pet.java` få en tilhørende `Pet.java.map`. Uten flagget skal filer, metadata og genereringsflyt være uendret. Med flagget skal selve koden fortsatt være byteidentisk ved ellers identiske kjøringer. En leser kan finne kartet ved å legge til `.map` på filnavnet.

Bruk denne testen fra første endring. La `api.yaml` referere til `models/pet.yaml`, der en egenskap heter `pet-id`. Generer feltet som `petId` og slå opp midt i navnet fra en uavhengig kartleser. Resultatet skal være nøkkelen `pet-id` i `models/pet.yaml`, med riktig linje og kolonne. Legg samme egenskapsnavn i en annen modell for å utelukke treff basert på tekst alene.

| Generert tekst | Forventet kildested |
|---|---|
| Modellnavn | Skjemanøkkelen i filen som definerer modellen. For en ekstern rot uten navn brukes den opprinnelige navngivende nøkkelen hvis den finnes. |
| Feltnavn og parameter | Egenskapsnøkkelen eller verdien av parameterens `name` |
| Metodenavn | Verdien av `operationId`, ellers HTTP-metodens nøkkel under riktig sti |
| Bruk av en referert type | Verdien av lokal `$ref`. Selve deklarasjonen peker til definisjonen. |
| Generert inline-modell | Det opprinnelige inline-skjemaet før det fikk et syntetisk navn |
| Fast maltekst og syntetisk kode uten entydig opphav | Ingen kobling. Et oppslag skal heller ikke arve forrige felts posisjon. |

## Gjennomføring i seks pull requests

### 1. Etabler dekningsmatrisen og avklar risikoen i malmotorene

Les alle implementasjoner med samme oppdagelsesmekanisme som CLI og sammenlign med [tjenesteregisteret](https://github.com/haakonph/openapi-generator/blob/master/modules/openapi-generator/src/main/resources/META-INF/services/org.openapitools.codegen.CodegenConfig), som hadde 173 unike klasseoppføringer ved gjennomgangen. Bruk generatornavn i rapporten. Registrer malmotor, biblioteksvariant, filtyper, direkte filskriving, serialisering og etterbehandling. Koble hver generator til et kjørbart eksempel fra prosjektet eller en egen minimal testspesifikasjon.

Bygg først et lite forsøk med Java, TypeScript Fetch, en Handlebars-test og OpenAPI YAML. Bevis at to identiske navn i ulike løkker kan skilles, med delmaler, escaping og navneendring. Mål byteidentitet. Avklar om motorenes offentlige API gir både aktiv kontekst og skrevet tekst per uttrykk. Hvis det mangler, prøv et avgrenset sporingspunkt i motorens uttrykksevaluering før utrullingen. Ikke baser løsningen på søk i ferdig kode eller skjulte markører i teksten.

### 2. Registrer posisjoner før parseren endrer dokumentene

[CodegenConfigurator](https://github.com/haakonph/openapi-generator/blob/master/modules/openapi-generator/src/main/java/org/openapitools/codegen/config/CodegenConfigurator.java#L730) aktiverer referanseoppløsning ved innlesing. Fang derfor råinnholdet ved lasting, også for eksterne referanser. Del samme dokumentbuffer mellom parser og posisjonsindeks. Undersøk først om parserens laster kan utvides. Hvis nødvendig, legg til en dokumentleverandør som begge bruker. Behold gjeldende regler for nettverk, autentisering og relative URI-er.

Indekser dokument-URI og RFC 6901 JSON Pointer til startposisjon for både nøkkel og verdi. Bruk YAML-hendelser og JSON-tokens med posisjoner. Konverter mot originalteksten og test CRLF, emoji, YAML-aliaser, escaping av skråstrek og tilde, samt sirkulære referanser. Hold brukssted og definisjon adskilt. La Java-klienter som sender inn en ferdig OpenAPI-modell, kunne levere kildeindeksen via `ClientOptInput`. Gi tydelig diagnose når originalteksten mangler.

### 3. Bevar opphav gjennom kodegenereringen

Opprett en kjørelokal tabell for objekter, felter og brukskontekst. Delte schemaobjekter kan ha flere brukssteder. Identitet alene er utilstrekkelig. Unngå å legge sporingsdata i serialiserbare `vendorExtensions`.

Før opphavet videre gjennom [normalisering og flattening](https://github.com/haakonph/openapi-generator/blob/master/modules/openapi-generator/src/main/java/org/openapitools/codegen/DefaultGenerator.java#L272), omdøping, kopiering og generatorenes egne transformasjoner. Koble det til [DefaultCodegen](https://github.com/haakonph/openapi-generator/blob/master/modules/openapi-generator/src/main/java/org/openapitools/codegen/DefaultCodegen.java#L3533) i `fromModel`, `fromProperty`, `fromOperation` og `fromParameter`. Dekk også responser, request bodies, enumverdier og webhooks. Gi overstyrte metoder en felles funksjon for å kopiere opphav. Ved sammenslåing av flere kilder velges den entydige deklarasjonen hvis den finnes. Registrer ellers et udekket tilfelle.

### 4. Mål posisjoner under rendering

[TemplateManager.write](https://github.com/haakonph/openapi-generator/blob/master/modules/openapi-generator/src/main/java/org/openapitools/codegen/TemplateManager.java#L184) mottar nå ferdig tekst. Utvid [TemplatingEngineAdapter](https://github.com/haakonph/openapi-generator/blob/master/modules/openapi-generator-core/src/main/java/org/openapitools/codegen/api/TemplatingEngineAdapter.java) med en bakoverkompatibel standardmetode som kan returnere tekst og intervaller. Eksisterende tredjepartsmotorer kan levere tekst og rapportere manglende sporing.

Implementer støtte i [Mustache](https://github.com/haakonph/openapi-generator/blob/master/modules/openapi-generator/src/main/java/org/openapitools/codegen/templating/MustacheEngineAdapter.java#L107) og [Handlebars](https://github.com/haakonph/openapi-generator/blob/master/modules/openapi-generator/src/main/java/org/openapitools/codegen/templating/HandlebarsEngineAdapter.java#L105). Knytt aktivt objekt og feltnavn til start og slutt i faktisk skrevet tekst etter escaping og innrykk. Håndter delmaler, lambdafunksjoner, hjelpere og flerlinjet tekst. En tellende Writer må kombineres med kunnskap om uttrykket som skrives.

For [OpenAPI YAML](https://github.com/haakonph/openapi-generator/blob/master/modules/openapi-generator/src/main/java/org/openapitools/codegen/languages/OpenAPIYamlGenerator.java#L131) sendes hele dokumentet inn som én verdi. Indekser det serialiserte resultatet etter struktur, koble det til opphavstabellen og forskyv intervallene ved innsetting. Bruk samme prinsipp for JSON. Gi generatorer som skriver direkte, en felles metode for å registrere fil og intervaller.

### 5. Skriv og valider kartet mot sluttfilen

Følg [ECMA-426](https://tc39.es/ecma426/). Bruk vanlige v3-kart med `version: 3`, `file`, `sources`, `names` og Base64-VLQ-kodede `mappings`. Bruk originalnavn i `names`. Sorter etter generert posisjon. Start et nytt segment på hver berørte linje og avslutt med et segment uten kilde når fast tekst følger. Test kolonner ved siden av hverandre og ved linjeskift.

Bruk nullbaserte linjer og UTF-16-kodeenheter internt for tekst. For andre tekstspråk enn JavaScript og CSS er dette en dokumentert prosjektkonvensjon. Binærfiler og uendrede statiske kopier holdes utenfor. Bruk relative URL-er fra kartfilen eller konfigurerte logiske kilder. Utelat `sourcesContent` som standard og fjern hemmeligheter, lokale absolutte stier og autentiseringsdata. Ikke legg generelle kommentarer i kildefilene. Automatisk oppdagelse i IDE-er og nettlesere krever separat integrasjon. For kompilert TypeScript må et eventuelt JS-kart kombineres med TS-kartet i byggeprosessen.

Samle kandidater i [DefaultGenerator](https://github.com/haakonph/openapi-generator/blob/master/modules/openapi-generator/src/main/java/org/openapitools/codegen/DefaultGenerator.java#L1408). Fullfør etter både `postProcessFile` og `config.postProcess()`. Tilpass rekkefølgen for `FILES` når funksjonen er på, og ta med kart i returnert filliste og metadata når aktivert. Hvis en formatter endrer innhold, kombiner formatterens kart med det opprinnelige eller bruk en verifiserbar tilpasning for formatteren. Uten sikker kobling må kjøringen rapportere manglende dekning og unngå utdaterte kart. Rydd bare tidligere generatoreide kart for omskrevne filer.

Respekter dry-run, ignore, skip-overwrite, minimal-update og delvis generering. Kontroller kollisjoner med eksisterende kart før skriving. Ved minimal-update kan kildeposisjonene endres selv om koden er identisk. Test dette eksplisitt.

### 6. Rull ut til samtlige generatorer

Eksponer samme av/på-valg gjennom CLI, Java-API, Maven og Gradle. Dokumenter hvordan kart slås opp, hvilke filer som er unntatt og hvordan egendefinerte motorer kan delta. Kjør først Java, Spring, TypeScript Fetch, Python, Go med formatering, Markdown, OpenAPI JSON og YAML. Utvid deretter etter felles malmotor og skrivemåte. Løs gjenværende avvik per generator.

## Når er arbeidet ferdig?

- CI oppdager automatisk nye generatorer. Hver registrert generator har en kjørbar test og et eksplisitt sett forventede koblinger for sine filtyper. Ingen generator kan passere kun ved å produsere en tom kartfil.
- En uavhengig leser, for eksempel `@jridgewell/trace-mapping`, slår opp faktiske posisjoner i sluttfilene. Test både korrekte treff og manglende treff på fast tekst. Kontroller leserens linjenummerering ved API-grensen.
- Rapporten viser forventede og korrekte treff, feiltreff, manglende treff og unntatte filer med grunn per generator. Alle forventede treff må stemme. Generatorer med uløste hull forblir åpne i matrisen.
- Kjør et representativt utvalg på hver PR og hele matrisen parallelt i CI før lansering. Sammenlign generert innhold med funksjonen av og på, mål tid og minne på store spesifikasjoner, og test samtidige kjøringer.
- En egen test flytter en nøkkel i en ekstern YAML-fil uten å endre generert kode. Kartet skal peke på den nye linjen. En annen test endrer kode etter rendering og bekrefter at feil kart aldri publiseres.

**Første beslutningspunkt** er slutten av PR 1. Det er da vi vet hvor mye arbeid som kreves i malmotorene og hvor mange generatorer som trenger særskilt håndtering. Estimer resten ut fra denne oversikten.
