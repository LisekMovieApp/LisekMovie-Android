# Wyniki prób Androida i Android TV na nowym serwerze, 24 grudnia 2026

Próby przeprowadził Claude na laptopie Przemka, na emulatorach telewizora i telefonu (API 36), z prawdziwymi filmami na
**nowym serwerze** 1.1.0-beta. Wersja próbna z gałęzi `faza-49-k`, commity c1a76ae i e787ee7. **To nie są prawdziwe
urządzenia.** Wcześniejsze próby: `docs/TEST_ANDROID_WYNIKI_2026-12-22.pl.md`.

| Co sprawdzono | Telewizor | Telefon |
|---|---|---|
| Logowanie | kodem: **zaliczone** | **zaliczone** |
| Start, powrót do zapisanego miejsca, przewijanie w obie strony | **zaliczone** | **zaliczone** |
| Obniżona jakość (serwer przygotowuje film) i powrót do oryginału | **zaliczone** | **zaliczone** |
| Zmiana dźwięku i napisów, także szybka i wybrana na stronie filmu | **zaliczone** | **zaliczone** |
| Statystyki razem z napisami | **zaliczone** | **zaliczone**, także przy największym tekście |
| Następny odcinek zachowuje jakość | **zaliczone** | **zaliczone** |
| Szukanie | **zaliczone** | **zaliczone** |
| Otwarcie i zamknięcie w ciągu sekundy | **zaliczone** | **zaliczone** |
| Zaznaczenie po „Wstecz”, kanał „Top 10” na ekranie telewizora | **zaliczone** | nie dotyczy |
| Obrót ekranu, obraz w obrazie | nie dotyczy | **zaliczone** |
| Pobranie odcinka, oglądanie bez sieci, powrót sieci | nie dotyczy | **zaliczone** |
| Film 4K: konwersja ponad limit serwera | czytelna odmowa | czytelna odmowa |

Emulator nie odtwarza dźwięku E-AC-3, więc serwer zamieniał go na AAC. Dlatego samoczynnego powrotu do oryginału
(serwer, P1-8) nie dało się tu zobaczyć; na Desktopie działa.

## Uwagi

| | Co się działo | Stan |
|---|---|---|
| 1 | Telefon, raz: po wolnym przewinięciu aplikacja sama obniżyła jakość do 720p, choć film się nie zacinał | **poprawione** (e2b5e2e): czekanie po starcie i przewinięciu nie obniża jakości |
| 2 | Telefon z największym tekstem: pierwsza linia napisów dotyka przycisku pauzy | bez zmian, drobiazg |
| 3 | TV, raz: zniknęło zaznaczenie po zamknięciu „Oglądaj z innymi” | nie powtórzono |
| 4 | TV, dwa razy: pojedyncze OK nie zadziałało; ręcznie 4 na 4 próby poprawne | prawdopodobnie tempo automatu, przyczyna niepotwierdzona |

O 12:32 serwer wylogował wszystkie urządzenia. To było poprawne: konto dostało wtedy rolę administratora.

@@RENEW@@

## Czego nie sprawdzono
- Żadnego prawdziwego telefonu ani telewizora, także takiego, który sam odtwarza E-AC-3.
- Napisów ASS i PGS, telewizji na żywo na nowym serwerze, poleceń z panelu, wspólnego oglądania z drugą osobą, mDNS.
- Zmiany nazwy dawnego kanału „LisekMovie: Top 10”: kanał mógł powstać od nowa.
