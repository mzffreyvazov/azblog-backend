# Blog Sources Backlog & Inventory

> **Note on "Live" status:** In this document, **Live** means the blog is still accessible at its original URL (in addition to existing on the Wayback Machine). Most of these blogs stopped posting years ago; only a very small number still publish regularly.
>
> **Post-fetch checklist for every source:**
> - Extract & preserve images (cover + in-post images).
> - Check Wayback Machine even for live blogs when older posts may have been deleted (e.g., `ilkinhajiyev.blogspot.com`).
> - Collect any author contact info / social links (from the blog or public web) so the curator can reach out and notify authors about `azblog`.
> - For multi-author sites (`journaleast.wordpress.com`, `mediamazar.com`, `parketinq.com`), export the full distinct author list for further research.

---

## 1. Already Fetched / Onboarded (58)

> *Last synced with live local database: `2026-12-21` (**27** ingested locally + **31** newly registered in `sources.yaml` for production ingest; **3,144** local posts [`2,825` public / `310` in triage / `9` rejected / `2,835` mirrored bodies], **54** unified local authors, **3,946** stored local images, **2,947** tracked outbound links).*

| Site / Blog | URL | Ingest Method | Activity / Hosting | Posts (Public / Triage) | Unique Authors | Local Images | Notes |
| :--- | :--- | :--- | :--- | :---: | :---: | :---: | :--- |
| Baku Research Institute | https://bakuresearchinstitute.org/ | `WORDPRESS_API` | `ACTIVE` / `EXTERNAL_LINK` | **100** (`100` / `0`) | 23 | — *(live hotlinks)* | Auto-published (`requires_triage: false`); `/en/` excluded |
| Əli Novruzov | http://alinovruzov.com/ | `WAYBACK_CDX` | `ARCHIVED_ONLY` / `ARCHIVED_MIRROR` | **155** (`81` / `73`) | 1 | `46` stored (`53` failed) | Full archive mirrored locally; essays live, short clippings in triage |
| Rasional | https://rasional.org/ | `WAYBACK_CDX` | `ARCHIVED_ONLY` / `ARCHIVED_MIRROR` | **28** (`25` / `2`) | 8 | `23` stored (`7` failed) | Archive (`wayback_to: 20220301`); `25` essays + `3` video samples |
| İlkin Hacıyev | https://ilkinhajiyev.blogspot.com/ | `BLOGGER_ATOM` + Wayback | `DORMANT_LIVE` / Hybrid `<2015` | **17** (`13` / `4`) | 1 | `39` stored (`0` failed) | Live feed + Wayback `archive_backfill: true`; `16` mirrored bodies (`bleed_count: 0`) |
| Araz Yusubov | https://arazyusubov.wordpress.com/ | `WORDPRESS_COM_API` | `ACTIVE` / Hybrid `<2015` | **40** (`38` / `2`) | 1 | `292` stored (`0` failed) | `31` pre-2015 posts locally mirrored; post-2015 link externally |
| Ülvi Həsənli | https://hipermilli.blogspot.com/ | `BLOGGER_ATOM` + Wayback | `DORMANT_LIVE` / Hybrid `<2015` | **32** (`23` / `9`) | 1 | `45` stored (`0` failed) | `29` mirrored bodies (2011–2012); Wayback backfill ✅ (`0` extra posts) |
| Altay Göyüşov | https://altaygeyushev.blogspot.com/ | `BLOGGER_ATOM` + Wayback | `DORMANT_LIVE` / Hybrid `<2015` | **5** (`4` / `1`) | 1 | `4` stored (`0` failed) | Live + Wayback backfill ✅ (`+1` deleted July 2011 essay recovered); unified under `/authors/altay-goyusov` |
| Flying Carpets and Broken Pipelines *(Arzu Qeybulla)* | https://flyingcarpetsandbrokenpipelines.blogspot.com/ | `BLOGGER_ATOM` | `DORMANT_LIVE` / Hybrid `<2015` | **653** (`423` / `230`) | 1 | `333` stored (`14` failed) | `547` pre-2015 mirrored; `106` post-2015 external links · ⏳ **Wayback snapshots not checked yet** |
| AmateurGourmets | https://amateurgourmets.blogspot.com/ | `BLOGGER_ATOM` + Wayback | `DORMANT_LIVE` / Hybrid `<2015` | **20** (`20` / `0`) | — | `0` *(text-only)* | Baku café/restaurant reviews (2011–2012); author anonymous; Wayback backfill ✅ (`0` extra posts) |
| Arif Hacılı | https://arifhajili.blogspot.com/ | `BLOGGER_ATOM` + Wayback | `DORMANT_LIVE` / Hybrid `<2015` | **9** (`3` / `6`) | 1 | `1` stored (`0` failed) | `6` mirrored (2010–2013); Wayback backfill ✅ (`+3` untitled 2010–2011 posts recovered) |
| Bəs bunu bilirdin mi? | https://bilirsenmi.blogspot.com/ | `BLOGGER_ATOM` + Wayback | `DORMANT_LIVE` / Hybrid `<2015` | **18** (`15` / `3`) | — | `16` stored (`0` failed) | `18` mirrored bodies (2012–2014); author anonymous; Wayback backfill ✅ (`0` extra posts) |
| Cavanşir Ağamalıyev | https://javan-javan.blogspot.com/ | `BLOGGER_ATOM` + Wayback | `DORMANT_LIVE` / Hybrid `<2015` | **16** (`6` / `10`) | 1 | `13` stored (`0` failed) | `15` pre-2015 mirrored, `1` post-2015 external (2011–2019); Wayback backfill ✅ (`0` extra posts) |
| Elçin İmanov (Yaram-az) | https://yaram-az.blogspot.com/ | `BLOGGER_ATOM` + Wayback | `DORMANT_LIVE` / Hybrid `<2015` | **20** (`14` / `6`) | 1 | `1` stored (`0` failed) | `20` mirrored bodies (2006–2008); unified under `/authors/elcin-imanov` (`Davood` aliased); Wayback backfill ✅ (`0` extra posts) |
| Erkin Qədirli | https://erkin13.blogspot.com/ | `BLOGGER_ATOM` + Wayback | `DORMANT_LIVE` / Hybrid `<2015` | **29** (`26` / `3`) | 1 | `4` stored (`0` failed) | `29` mirrored bodies (2007–2012, avg 1,095 words); full-page short-feed fetch; Wayback backfill ✅ (`+1` deleted Jan 2007 essay) |
| Firudin Allahverdi | https://fallahverdi.blogspot.com/ | `BLOGGER_ATOM` + Wayback | `ACTIVE` / Hybrid `<2015` | **71** (`42` / `29`) | 1 | `87` stored (`2` failed) | `69` mirrored (2009–2012) + `2` active 2026 external links; Wayback backfill ✅ (`+2` deleted May 2010 essays) |
| Janice in Baku | https://janiceinbaku.blogspot.com/ | `BLOGGER_ATOM` | `DORMANT_LIVE` / Hybrid `<2015` | **311** (`80` / `230`) | 1 | `228` stored (`0` failed) | `311` mirrored bodies (2009–2011) · ⏳ **Wayback snapshots not checked yet** |
| Kənan Kərimzadə | https://kanankarim.blogspot.com/ | `BLOGGER_ATOM` | `DORMANT_LIVE` / Hybrid `<2015` | **203** (`42` / `161`) | 1 | `233` stored (`10` failed) | `183` pre-2015 mirrored + `20` 2015 external; full-page short-feed fetch · ⏳ **Wayback snapshots not checked yet** |
| Orxan Abdulla | https://orxanabdulla.blogspot.com/ | `BLOGGER_ATOM` + Wayback | `DORMANT_LIVE` / Hybrid `<2015` | **2** (`0` / `2`) | 1 | `0` *(external)* | `2` Oct 2018 live posts (`Keçmişə Məktub`); `1` deleted Jul 2011 post (`Dindar Ataistlər`) exists on Wayback under `?`-suffixed URL |
| Ramil Qafarov | https://azadig.blogspot.com/ | `BLOGGER_ATOM` | `DORMANT_LIVE` / Hybrid `<2015` | **200** (`198` / `2`) | 1 | `387` stored (`2` failed) | `192` pre-2015 mirrored + `8` post-2015 external (`Azadıq Biz`, 2010–2016) · ⏳ **Wayback snapshots not checked yet** |
| Rövşən Əsədov | https://rovshenasadov.blogspot.com/ | `BLOGGER_ATOM` | `DORMANT_LIVE` / Hybrid `<2015` | **104** (`70` / `34`) | 1 | `167` stored (`1` failed) | `103` pre-2015 mirrored + `1` post-2015 external (2011–2015); unified under `/authors/rovsen-esedov` · ⏳ **Wayback snapshots not checked yet** |
| Yeni Dövr *(Elxan Eloğlu)* | https://yeni-dovr.blogspot.com/ | `BLOGGER_ATOM` | `DORMANT_LIVE` / Hybrid `<2015` | **235** (`120` / `115`) | 1 | `365` stored (`13` failed) | `235` mirrored bodies (2012–2014); author identified as **Elxan Eloğlu** (`El XAN ELOĞLU`) · ⏳ **Wayback snapshots not checked yet** |
| Zaur Qurban | https://zaurqurban.blogspot.com/ | `BLOGGER_ATOM` | `DORMANT_LIVE` / Hybrid `<2015` | **162** (`114` / `48`) | 1 | `0` *(pre-2015 text-only)* | `133` pre-2015 mirrored + `29` post-2015 external (2011–2018); author confirmed **Zaur Qurban** (`zaur` aliased) · ⏳ **Wayback snapshots not checked yet** |
| Bəyim Həsənli | https://beyimhasanli.wordpress.com/ | `WORDPRESS_COM_API` | `DORMANT_LIVE` / Hybrid `<2015` | **109** (`71` / `38`) | 1 | `159` stored (`0` failed) | `105` pre-2015 mirrored + `4` post-2015 external (2011–2020); unified under `/authors/beyim-hesenli` · *(local DB; pending Heroku ingest)* |
| Pərviz Əzimov | https://pervizazimov.wordpress.com/ | `WORDPRESS_COM_API` | `DORMANT_LIVE` / Hybrid `<2015` | **90** (`74` / `16`) | 1 | `88` stored (`7` failed) | `90` mirrored bodies (2009–2012); unified under `/authors/perviz-ezimov` · *(local DB; pending Heroku ingest)* |
| Emil Bağırov | https://sakitoglu.wordpress.com/ | `WORDPRESS_COM_API` | `DORMANT_LIVE` / Hybrid `<2015` | **72** (`56` / `16`) | 1 | `244` stored (`0` failed) | `71` pre-2015 mirrored + `1` 2015 external (2010–2015); photo-rich; unified under `/authors/emil-bagirov` · *(local DB; pending Heroku ingest)* |
| Ülvi Telmansoy | https://telmansoy.wordpress.com/ | `WORDPRESS_COM_API` | `DORMANT_LIVE` / Hybrid `<2015` | **43** (`16` / `27`) | 1 | `72` stored (`7` failed) | `42` mirrored bodies (2010–2012); unified under `/authors/ulvi-telmansoy` · *(local DB; pending Heroku ingest)* |
| Etibar Salmanlı | https://etibarli.wordpress.com/ | `WORDPRESS_COM_API` | `ACTIVE` / Hybrid `<2015` | **400** (`302` / `98`) | 1 | `975` stored (`39` failed) | `380` pre-2015 mirrored + `20` post-2015 external (2010–2026); active blog; unified under `/authors/etibar-salmanli` · *(local DB; pending Heroku ingest)* |
| Kamal Ələkbərov | https://obrazlar.wordpress.com/ | `WORDPRESS_COM_API` | `DORMANT_LIVE` / Hybrid `<2015` | **~39** *(pending ingest)* | 1 | — | Verified live (2010–2014, `e-Kamal`); unified under `/authors/kamal-elekberov` · *(registered in `sources.yaml`, pending Heroku ingest)* |
| Kənan Qasımlı | https://qasimli.wordpress.com/ | `WORDPRESS_COM_API` | `DORMANT_LIVE` / Hybrid `<2015` | **~39** *(pending ingest)* | 1 | — | Verified live (2011–2013); unified under `/authors/kenan-qasimli` · *(registered in `sources.yaml`, pending Heroku ingest)* |
| Murad Əhməd | https://muradahmed.wordpress.com/ | `WORDPRESS_COM_API` | `DORMANT_LIVE` / Hybrid `<2015` | **~17** *(pending ingest)* | 1 | — | Verified live (2011); unified under `/authors/murad-ehmed` · *(registered in `sources.yaml`, pending Heroku ingest)* |
| Pünhan İmam | https://punhani.wordpress.com/ | `WORDPRESS_COM_API` | `DORMANT_LIVE` / Hybrid `<2015` | **~16** *(pending ingest)* | 1 | — | Verified live (2011–2012); unified under `/authors/punhan-imam` · *(registered in `sources.yaml`, pending Heroku ingest)* |
| Elmir Mirzəyev | https://elmirmirzoev.wordpress.com/ | `WORDPRESS_COM_API` | `DORMANT_LIVE` / Hybrid `<2015` | **~14** *(pending ingest)* | 1 | — | Verified live (2010–2013); unified under `/authors/elmir-mirzeyev` · *(registered in `sources.yaml`, pending Heroku ingest)* |
| Hacı Hacılı | https://hajishoot.wordpress.com/ | `WORDPRESS_COM_API` | `DORMANT_LIVE` / Hybrid `<2015` | **~22** *(pending ingest)* | 1 | — | Verified live (2011); unified under `/authors/haci-hacili` · *(registered in `sources.yaml`, pending Heroku ingest)* |
| Vüsalə Əlibəyli | https://alibayli.wordpress.com/ | `WORDPRESS_COM_API` | `DORMANT_LIVE` / Hybrid `<2015` | **~12** *(pending ingest)* | 1 | — | Verified live (2009); unified under `/authors/vusale-elibeyli` · *(registered in `sources.yaml`, pending Heroku ingest)* |
| Xancan Kərimov | https://xancano.wordpress.com/ | `WORDPRESS_COM_API` | `DORMANT_LIVE` / Hybrid `<2015` | **~30** *(pending ingest)* | 1 | — | Verified live (2010–2019); unified under `/authors/xancan-kerimov` · *(registered in `sources.yaml`, pending Heroku ingest)* |
| Cabbar Savalanlı | https://jabbarsavalan.wordpress.com/ | `WORDPRESS_COM_API` | `DORMANT_LIVE` / Hybrid `<2015` | **~39** *(pending ingest)* | 1 | — | Verified live (2011–2012); unified under `/authors/cabbar-savalanli` · *(registered in `sources.yaml`, pending Heroku ingest)* |
| Rəşad Babalı | https://reschadbabali.wordpress.com/ | `WORDPRESS_COM_API` | `DORMANT_LIVE` / Hybrid `<2015` | **~276** *(pending ingest)* | 1 | — | Verified live (2010–2018); unified under `/authors/resad-babali` · *(registered in `sources.yaml`, pending Heroku ingest)* |
| Kritikaparat | https://kritikaparat.wordpress.com/ | `WORDPRESS_COM_API` | `DORMANT_LIVE` / Hybrid `<2015` | **~6** *(pending ingest)* | 1 | — | Literary/cultural podcast hosted by **Əli Novruzov, Cavid Ramazanov, Mirmehdi Ağaoğlu** (2021–2022, WP login `netolchok`); unified under `/authors/kritikaparat` · *(registered in `sources.yaml`, pending Heroku ingest)* |
| Ateist adam | https://ateistadam.wordpress.com/ | `WORDPRESS_COM_API` | `DORMANT_LIVE` / Hybrid `<2015` | **~28** *(pending ingest)* | 1 | — | Verified live (2009–2016, pseudonymous); unified under `/authors/ateist-adam` · *(registered in `sources.yaml`, pending Heroku ingest)* |
| NA's Lab | https://nalab.wordpress.com/ | `WORDPRESS_COM_API` | `DORMANT_LIVE` / Hybrid `<2015` | **~18** *(pending ingest)* | 1 | — | Verified live (2008–2009); unified under `/authors/nas-lab` · *(registered in `sources.yaml`, pending Heroku ingest)* |
| Rza Kazımov | https://worldandwe.wordpress.com/ | `WORDPRESS_COM_API` | `DORMANT_LIVE` / Hybrid `<2015` | **~26** *(pending ingest)* | 1 | — | Verified live (2011–2012, `rzakazimov`); unified under `/authors/rza-kazimov` · *(registered in `sources.yaml`, pending Heroku ingest)* |
| Ziya Zamanlı | https://zzamanli.wordpress.com/ | `WORDPRESS_COM_API` | `DORMANT_LIVE` / Hybrid `<2015` | **~10** *(pending ingest)* | 1 | — | Verified live (2011–2012, *"Jan Fransua Lorinin blogu"* / `ziyazamanli`; corrected from earlier Ülvi Həsənli misattribution); unified under `/authors/ziya-zamanli` · *(registered in `sources.yaml`, pending Heroku ingest)* |
| One Schizophrenic's blog | https://brainreformer.wordpress.com/ | `WORDPRESS_COM_API` | `DORMANT_LIVE` / Hybrid `<2015` | **~42** *(pending ingest)* | 1 | — | Verified live (2011–2012, author handle `ismailnur`); unified under `/authors/ismailnur` · *(registered in `sources.yaml`, pending Heroku ingest)* |
| Turxan Kərimov | https://turkhan.wordpress.com/ | `WORDPRESS_COM_API` | `DORMANT_LIVE` / Hybrid `<2015` | **~337** *(pending ingest)* | 1 | — | Verified live (2010–2013); unified under `/authors/turxan-kerimov` · *(registered in `sources.yaml`, pending Heroku ingest)* |
| Şahnaz Həsənova | https://kingwhim.blogspot.com/ | `BLOGGER_ATOM` | `DORMANT_LIVE` / Hybrid `<2015` | **~29** *(pending ingest)* | 1 | — | Verified live (2010–2013, *"Dünya dağılmayacaq"*); unified under `/authors/sahnaz-hesenova` · *(registered in `sources.yaml`, pending Heroku ingest)* |
| Əli İsmayılov | https://xeyali.blogspot.com/ | `BLOGGER_ATOM` | `DORMANT_LIVE` / Hybrid `<2015` | **~9** *(pending ingest)* | 1 | — | Verified live (2009–2014, *"Təsəvvür elə ki"*); unified under `/authors/eli-ismayilov` · *(registered in `sources.yaml`, pending Heroku ingest)* |
| Təbriz Önər | https://tebrizoner.blogspot.com/ | `BLOGGER_ATOM` | `DORMANT_LIVE` / Hybrid `<2015` | **~14** *(pending ingest)* | 1 | — | Verified live (2011–2012, short-feed Blogger blog with full-page fetch); unified under `/authors/tebriz-oner` · *(registered in `sources.yaml`, pending Heroku ingest)* |
| Ərəstun Oruclu | http://arastunorujlu.blogspot.com/ | `BLOGGER_ATOM` | `DORMANT_LIVE` / Hybrid `<2015` | **~109** *(pending ingest)* | 1 | — | Live (latest 2022-02-14); unified under `/authors/erestun-oruclu` · *(registered in `sources.yaml`, pending Heroku ingest)* |
| İsa Qəmbər | https://isagambar.blogspot.com/ | `BLOGGER_ATOM` | `DORMANT_LIVE` / Hybrid `<2015` | **~237** *(pending ingest)* | 1 | — | Live (latest 2016-05-05); unified under `/authors/isa-qember` · *(registered in `sources.yaml`, pending Heroku ingest)* |
| OL! (Blogspot) | https://ol-az.blogspot.com/ | `BLOGGER_ATOM` | `DORMANT_LIVE` / Hybrid `<2015` | **~406** *(pending ingest)* | Multi | — | Live old Blogspot version of `ol-az.org` (latest 2009-10-15); multi-author · *(registered in `sources.yaml`, pending Heroku ingest)* |
| Əli Kərimli | https://akarimli.wordpress.com/ | `WORDPRESS_COM_API` | `DORMANT_LIVE` / Hybrid `<2015` | **~300** *(pending ingest)* | 1 | — | Live (2010–2015); unified under `/authors/eli-kerimli` · *(registered in `sources.yaml`, pending Heroku ingest)* |
| JournalEast | https://journaleast.wordpress.com/ | `WORDPRESS_COM_API` | `DORMANT_LIVE` / Hybrid `<2015` | **~210** *(pending ingest)* | Multi | — | Live journalism site (2008–2012); multi-author — export distinct author list after ingest · *(registered in `sources.yaml`, pending Heroku ingest)* |
| Əhməd Muxtar | https://ahmedphoto.wordpress.com/ | `WORDPRESS_COM_API` | `DORMANT_LIVE` / Hybrid `<2015` | **~547** *(pending ingest)* | 1 | — | Live photo blog (2008–2018); unified under `/authors/ehmed-muxtar` · *(registered in `sources.yaml`, pending Heroku ingest)* |
| Aygül Salehova | http://ayukutopik.wordpress.com/ | `WAYBACK_CDX` | `ARCHIVED_ONLY` / `ARCHIVED_MIRROR` | **~25** *(65 HTML URLs, pending ingest)* | 1 | — | Wayback archive (private on live URL); unified under `/authors/aygul-salehova` · *(registered in `sources.yaml`, pending Heroku ingest)* |
| Cavid Qocalı | http://cavidqocali.wordpress.com/ | `WAYBACK_CDX` | `ARCHIVED_ONLY` / `ARCHIVED_MIRROR` | **~94** *(149 HTML URLs, pending ingest)* | 1 | — | Wayback archive (private on live URL); unified under `/authors/cavid-qocali` · *(registered in `sources.yaml`, pending Heroku ingest)* |
| Elçin İmanov (Doktormann) | https://doktormann.wordpress.com/ | `WAYBACK_CDX` | `ARCHIVED_ONLY` / `ARCHIVED_MIRROR` | **~119** *(184 HTML URLs, pending ingest)* | 1 | — | Wayback archive; same author as `yaram-az.blogspot.com` (`/authors/elcin-imanov`) · *(registered in `sources.yaml`, pending Heroku ingest)* |
| Natiq Ədilov | http://natig-adilov.blogspot.com/ | `WAYBACK_CDX` | `ARCHIVED_ONLY` / `ARCHIVED_MIRROR` | **~86** *(87 HTML URLs, pending ingest)* | 1 | — | Wayback archive; same author as `natiqadilov.com` (`/authors/natiq-edilov`, alias `Analoqlu`) · *(registered in `sources.yaml`, pending Heroku ingest)* |
| Natiq Cavadlı | https://cavadli.blogspot.com/ | `BLOGGER_ATOM` | `DORMANT_LIVE` / Hybrid `<2015` | **~25** *(pending ingest)* | 1 | — | Live (latest 2013-01-02, handle `cavadli`); unified under `/authors/natiq-cavadli` · *(registered in `sources.yaml`, pending Heroku ingest)* |

---

## 2. Backlog — Live / Accessible Blogspot & Blogger (2)

| URL | Author | Status | Notes / Action Items |
| :--- | :--- | :--- | :--- |
| http://mammadova.blogspot.com/ | Ulduz *(check)* | Live | Live title shows `tamilla.zengi@gmail.com` (12 untitled posts, latest 2014-03-19) — verify identity before onboarding |
| https://profliqa.blogspot.com/ | Multiple authors | Live (dormant) | `Litparad` — 21,295 posts (latest 2023-07-17); needs selective/filtered strategy + distinct author extraction |

---

## 3. Backlog — Live / Accessible WordPress.com, LiveJournal, Tumblr & Other (7)

| URL | Author | Status | Notes / Action Items |
| :--- | :--- | :--- | :--- |
| https://ilgarmammadov.livejournal.com/ | İlqar Məmmədov | Live (LiveJournal) | LiveJournal platform — will need LiveJournal/Atom ingestion support |
| https://telmansoy.livejournal.com/ | Ülvi Telmansoy | Live (LiveJournal) | Same author as `telmansoy.wordpress.com` (unify under `/authors/ulvi-telmansoy`); LiveJournal/Atom ingestion support needed |
| https://ayxantan.tumblr.com/ | Ayxan Tanı | Live (Tumblr) | Tumblr platform — will need Tumblr RSS/API or HTML ingestion support |
| https://www.rferl.org/author/rfe-rls-azerbaijani-service/uvv_qr | RFE/RL's Azerbaijani Service | Live (RSS) | RSS feed available on the author page |
| https://mzffreyvazov-me.vercel.app/ | Müzəffər Eyvazov | Live | Curator's own site — skip Wayback check; **flag all posts for triage** (curator will manually select which to publish) |
| https://www.musavat.biz/author/elnur-mecidli_161 | Elnur Məcidli | Live | Check/find other possible websites or blogs by this author |
| https://varyox.az/ | Multiple authors | Live | Multi-author site — extract distinct author list for follow-up research |

---

## 4. Backlog — Wayback Machine Archives (Private / Defunct / Repurposed Domains) (35)

| URL | Author | Status | Notes / Action Items |
| :--- | :--- | :--- | :--- |
| http://arazbayram.blogspot.com/ | Araz Bayram | Wayback | **Domain repurposed/hijacked on 2015-10-01** by an English architecture/interior blog ("Ivanka", 2,139 posts); pull pre-Oct-2015 Azerbaijani blog from Wayback using `wayback_to: "20150930"` once Archive.org is back up |
| https://javideas.wordpress.com/ | Cavid Həsənov | Wayback | Available on Wayback Machine |
| http://meslehetdir.com/ | — | Wayback | Check era cutoff & author(s) |
| https://qurbanovelgun.wordpress.com/ | Elgün Qurbanov | Wayback | — |
| http://azerbaidjannews.blogspot.com/ | Elşən Mustafayev | Wayback | — |
| http://amrullayev.blogspot.com/ | Emin Əmrullayev | Wayback | — |
| http://azerbaijanandglobe.blogspot.com/ | Fareed Shafee | Wayback | — |
| http://www.gularazim.blogspot.com/ | Gülarə Əzimzadə | Wayback | Invite-only on live URL; snapshots exist on Wayback Machine |
| http://mushvigmammadov.blogspot.com/ | Müşfiq Məmmədov | Wayback | **Domain repurposed/spam on live URL** (shows leaked movies); pull genuine older blog posts from Wayback using `wayback_to` cutoff |
| http://uguraydin.wordpress.com/ | Mehmet Uğur Aydın | Wayback | — |
| http://mediamazar.com/ | Multiple authors *(likely)* | Wayback | Extract full list of individual authors if multi-author |
| http://www.natiqadilov.com/ | Natiq Ədilov | Wayback | Same author as `natig-adilov.blogspot.com` |
| http://jafarli.blogspot.com/ | Orxan Cəfərli | Wayback | — |
| http://parketinq.com/ | Parketinq yoxsa Marketinq? *(multiple authors)* | Wayback | Extract full list of individual authors if multi-author |
| http://monoloq.com/ | Səbinə | Wayback | **Domain repurposed** (now a foreign fashion site); set `wayback_to` cutoff so only Səbinə's Azerbaijani blog era is fetched |
| http://podkast.az/ | Səsin gəlsin | Wayback | **Domain repurposed** (now a different site); set `wayback_to` cutoff to earlier dates |
| http://bakupost.org/ | — | Wayback | Check era cutoff (verify against later news site reuse if any) |
| http://southcaucasus.blogspot.com/ | — | Wayback | — |
| https://problemlerimiz.blogspot.com/ | Vahid Məsimov | Wayback | — |
| http://vugarbahman.wordpress.com/ | Vüqar Bəhmənzadə | Wayback | — |
| http://vugarsalamli.blogspot.com/ | Vüqar Salamlı | Wayback | — |
| http://xebercioqlan.wordpress.com/ | Xəbərçi oğlan | Wayback | — |
| http://khayala.tumblr.com/ | Xəyalə Məmmədova | Wayback (Tumblr) | Tumblr archive — verify HTML structure in Wayback snapshots |
| http://ezizka.blogspot.com/ | Əziz Kərimov | Wayback | — |
| http://sympathy4thedevil.wordpress.com/ | İlkin Qəmbəri | Wayback | — |
| http://azadgenc.blogspot.com/ | Azad Gənclik Təşkilatı | Wayback | Feed URL was `http://azadgenc.blogspot.com/feeds/posts/default` (not live) |
| http://baxram.wordpress.com/ | — | Wayback | — |
| http://kananalizadeh.wordpress.com/ | Kənan Əlizadə | Wayback | Kənan Əlizadənin Blogu |
| http://hasanli.posterous.com/ | Məcid Həsənli | Wayback (Posterous) | Məcid Həsənlinin bloqu (defunct Posterous platform — verify Wayback snapshots) |
| http://narminhasanli.wordpress.com/ | Nərmin Həsənli | Wayback | Feed URL was `http://narminhasanli.wordpress.com/feed/` |
| http://tmardanli.wordpress.com/ | Tural Mərdanlı | Wayback | Tural Mərdanlının bloqu (feed URL was `http://tmardanli.wordpress.com/feed/`) |
| http://turalshikhli.blogspot.com/ | Tural Şıxlı | Wayback | — |
| https://toofiy.blogspot.com/ | Təbriz Önər | Wayback | Same author as `tebrizoner.blogspot.com` |
| http://azblog.org/ | Multiple authors *(2011 aggregator)* | Wayback | Original `azblog.org` (created in 2011, inactive, Wayback-only) — predecessor aggregator very similar to this app; extract & ingest all listed authors/blogs from archived snapshots (use `wayback_to` cutoff before current domain reuse) |
| https://www.ol-az.org/ | Multiple authors | Wayback | Archived multi-author site; older live version exists at `https://ol-az.blogspot.com/` (Section 2) |

---

## Inventory Summary

| Metric | Count |
| :--- | :---: |
| **Total sites tracked** | **102** |
| **Already fetched & onboarded** | **58** (`Baku Research Institute`, `Əli Novruzov`, `Rasional`, `İlkin Hacıyev`, `Araz Yusubov`, `Ülvi Həsənli`, `Altay Göyüşov`, `Flying Carpets and Broken Pipelines`, `AmateurGourmets`, `Arif Hacılı`, `Bəs bunu bilirdin mi?`, `Cavanşir Ağamalıyev`, `Elçin İmanov (Yaram-az)`, `Erkin Qədirli`, `Firudin Allahverdi`, `Janice in Baku`, `Kənan Kərimzadə`, `Orxan Abdulla`, `Ramil Qafarov`, `Rövşən Əsədov`, `Yeni Dövr`, `Zaur Qurban`, `Bəyim Həsənli`, `Pərviz Əzimov`, `Emil Bağırov`, `Ülvi Telmansoy`, `Etibar Salmanlı`, `Kamal Ələkbərov`, `Kənan Qasımlı`, `Murad Əhməd`, `Pünhan İmam`, `Elmir Mirzəyev`, `Hacı Hacılı`, `Vüsalə Əlibəyli`, `Xancan Kərimov`, `Cabbar Savalanlı`, `Rəşad Babalı`, `Kritikaparat`, `Ateist adam`, `NA's Lab`, `Rza Kazımov`, `Ziya Zamanlı`, `One Schizophrenic's blog`, `Turxan Kərimov`, `Şahnaz Həsənova`, `Əli İsmayılov`, `Təbriz Önər`, `Ərəstun Oruclu`, `İsa Qəmbər`, `OL! (Blogspot)`, `Əli Kərimli`, `JournalEast`, `Əhməd Muxtar`, `Aygül Salehova`, `Cavid Qocalı`, `Elçin İmanov (Doktormann)`, `Natiq Ədilov`, `Natiq Cavadlı`) |
| **Remaining in backlog** | **44** (`2` Live/Check Blogspot + `7` Live/Check WordPress/LiveJournal/Tumblr/Other + `35` Wayback Archives) |
| **Total ingested posts** | **3,144** (`2,825` published/featured · `310` pending triage · `9` rejected · `2,835` locally mirrored) |
| **Unified canonical authors (`authors` table)** | **54** |
| **Preserved local media assets** | **3,946 `STORED`** |
