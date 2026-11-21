# Pley-päivitys (Android TV)

Pieni itsenäinen kuvake TV:n launcheriin, joka päivittää sekä itsensä että
[Pley for Androidin](https://github.com/pley-media-server/pley) (paketti
`com.formandelement.pley`) suoraan koneelta, ilman tietokonetta tai adb:tä.

## Mitä se tekee

Avaa kuvake "Pley-päivitys" TV:n sovelluslistassa. Sovellus toimii
järjestyksessä:

1. **Tarkistaa itsensä ensin:** onko GitHub-repon (oletuksena oma
   yksityinen repo, esim. `tunnus/pley-paivitys`) viimeisimmässä
   julkaisussa uudempi `pley-paivitys-<versio>.apk` kuin itse on?
   - uudempi → lataa sen ja avaa asennusdialogin → paina **Asenna** →
     sovellus korvaa itsensä ja pyytää avaamaan kuvakkeen uudelleen
     (uusi versio jatkaa suoraan Pleyn tarkistuksesta);
   - sama/vanha → jatketaan suoraan.
   - Jos tokenia ei ole asetettu, tämä vaihe ohitetaan hiljaisesti.
2. **Pley:** hakee Pleyn uusimman `pley-android-<versio>.apk`:n
   GitHub-julkaisuista (käy läpi 15 uusinta, koska osa julkaisuista on
   pelkkiä palvelinjulkaisuja) ja vertaa asennettuun:
   - sama versio → "on jo ajan tasalla", sulkeutuu itsestään;
   - uusi versio → lataa ~7 Mt ja avaa asennusdialogin →
     paina **Asenna** kaukosäätimellä, valmis;
   - Pley:tä ei ole asennettuna → asentaa uusimman version.

Täysin hiljaista asennusta (ilman yhtä "Asenna"-painallusta) Android ei
salli millekään tavalliselle asentajalle ilman root-oikeuksia. Play Protect
saattaa ensimmäisillä kerroilla pyytää lisävahvistuksen ("Asenna silti").

## Kääntäminen

```bash
./build.sh        # -> pley-paivitys-<versio>.apk
```

`build.sh` lukee version manifestista, toimii x86_64:llä ja arm64:lla
(Raspberry Pi 4:llä natiivityökalut aapt2/zipalign korvataan
[Commit451/android-arm-build-tools](https://github.com/Commit451/android-arm-build-tools)-projektin
ARM64-binääreillä), asentaa JDK:n ja Android SDK:n tarvittaessa itse ja
generoi `Config.java`:n (repo-slug + token), jota ei ikinä committata.

## Version julkaisu (releaset, joita sovellus itse seuraa)

1. Nosta versiota: `AndroidManifest.xml` → `android:versionName="1.1"`
   (+ `android:versionCode` yhdellä).
2. `git-sync-projects.sh sync pley-paivitys` (tai `git add -A && git
   commit && git push`) — repo päivittyy GitHubiin.
3. `git tag v1.1 && git push origin v1.1`
4. GitHub Actions rakentaa APK:n ja luo julkaisun `v1.1`, johon liite
   `pley-paivitys-1.1.apk` ilmestyy. TV:n kuvake huomaa sen seuraavalla
   avauskerralla.

CI vaatii reposta kaksi salaisuutta (Settings → Secrets → Actions):

- `UPDATER_TOKEN` — hienojakoinen PAT (Developer settings → Fine-grained
  tokens: vain tämä repo, vain Contents: Read-only). Sama token Pi:llä
  tiedostossa `~/.config/pley-paivitys/token`, jotta myös Pi:llä
  käännetyt APK:t saavat tarkistuksen toimimaan. Funktionaalisesti
  paljastuu pahimmillaan APK:sta, joten riski = kyseisen trivial-sovelluksen
  reposisällön lukuoikeus.
- `KEYSTORE_BASE64` — release.keystore base64-muodossa. Avaimen teet kerran:
  `keytool -genkeypair -keystore release.keystore -alias pleyupdate -keyalg
  RSA -keysize 2048 -validity 10000` (salasanat `android`/`android`),
  säilytät sen projektikansiossa (gitignore estää commitin) ja
  varmuuskopioit talteen repojen ulkopuolelle, sitten
  `base64 -w0 release.keystore` → secret.

**Allekirjoituksen yhtenäisyys on pakko:** TV asentaa uuden version vanhan
päälle vain jos allekirjoitusavain on sama. Siksi sama `release.keystore`
käy sekä Pi-käännöksissä (`build.sh` käyttää sitä automaattisesti) että
CI:ssä (`KEYSTORE_BASE64`).

## Repon luonti (kertaluonteinen)

`./init-repo.sh` hoitaa koko alkujärjestelyn: luo yksityisen repon
`omistaja/pley-paivitys`, tekee SSH-deploy-avaimen ja origin-remoten
(cronin git-sync käyttää samaa avainta, ei PAT-tokenia), asettaa Actions-
secretit `KEYSTORE_BASE64` (allekirjoitusavain) ja `UPDATER_TOKEN`
(self-updaten PAT) sekä tekee ensimmäisen commitin ja pushin.

Edellytykset, jotka teet itse kerran:

1. `gh auth login` (gh CLI Pi:llä)
2. Hienojakoinen PAT GitHubin selaimessa: Settings → Developer settings →
   Fine-grained tokens, valitse vain tämä repo, **Contents: read-only** →
   tallenna tiedostoon `~/.config/pley-paivitys/token`

Jos token tai release.keystore puuttuu, skripti hoitaa loput vaiheet ja
kertoo miten puuttuva osa täydennetään (aja se sitten uudelleen).

Käyttö: `./init-repo.sh [omistaja/pley-paivitys]` (ilman argumenttia
käyttää git-käyttäjänimen tai aiemman repo-tiedoston oletusta).

## Asennus TV:hen (kertaluonteinen)

1. Lataa uusin `pley-paivitys-<versio>.apk` GitHub-releasesivulta.
2. Asenna puhelimeen ja TV:hen Play Storesta **Send Files to TV**
   -sovellus ja siirrä sillä APK TV:hen (TV:n globaalista
   sovellusluettelosta: Send Files to TV → Receive).
3. Avaa APK TV:n tallennustiedostosta: asenna TV:hen jokin
   tiedostonhallinta (esim. **Files by Google** tai **X-plore**), anna
   sille lupa asentaa tuntemattomia sovelluksia (Asetukset → Sovellukset
   → Tietoturva ja rajoitukset → Asenna tuntemattomia sovelluksia →
   tiedostonhallinta → Salli) ja avaa siirretty APK → Asenna.

4. Avaa TV:n sovellusluettelosta "Pley-päivitys". Se pyytää lupaa asentaa
   tuntemattomia sovelluksia (Asetukset → Sovellukset → Tietoturva ja
   rajoitukset → Asenna tuntemattomia sovelluksia → Pley-päivitys →
   Salli) ja ohjaa asetusruutuun. Kun lupa on annettu, avaa kuvake
   uudelleen.

## Rutiini

TV:llä: "Pley-päivitys" -kuvake → tarvittaessa "Asenna" (oma päivitys)
→ avaa uudelleen → "Asenna" (Pley) → valmis. Kestää n. 10–60 s. Kuvake
toimii aina kun TV sattuu olemaan päällä; mikään ajastus tai
palvelintehtävä ei ole sidoksissa TV:n hereilläoloon.

## Tekniset yksityiskohdat

- Yksittäinen Java-tiedosto (`UpdateActivity.java`), ei kirjastoriippuvuuksia.
- Versiovertailut numerotarkasti pisteellä erotetuilla numerokentillä (`1.2` > `1.1.9`); Pleyn
  osalta suora merkkijonovertailu assetin nimen ja asennetun
  `versionName`n välillä.
- Yksityisen repon release-assetin lataus tapahtuu assetin API-URL:lla ja
  `Authorization: Bearer` -otsikolla (browser_download_url ei toimisi).
- Jos Pley joskus ilmestyy Google Play Storeen (projektissa on jo valmiina
  store-variantti .aab-muodossa), kannattaa ottaa se: silloin Pleyn
  päivitykset hoituvat kokonaan itsestään.
