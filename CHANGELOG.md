# Changelog

## [1.25.0](https://github.com/yschimke/homeassistant-remotecompose/compare/v1.24.0...v1.25.0) (2027-01-02)


### Features

* **wall:** open a panel's Wall panels page from its device in Home Assistant ([#2278](https://github.com/yschimke/homeassistant-remotecompose/issues/2278)) ([e99e43d](https://github.com/yschimke/homeassistant-remotecompose/commit/e99e43db34d1faa5b921f84eeb3299b15a132e16))


### Bug Fixes

* **wall:** leave the radio more memory while a page is built ([#2282](https://github.com/yschimke/homeassistant-remotecompose/issues/2282)) ([cdc6488](https://github.com/yschimke/homeassistant-remotecompose/commit/cdc6488fd8742de5996ef084382e7ab39dfaa867))
* **wall:** never take a finger that slid away and came back as a press ([#2280](https://github.com/yschimke/homeassistant-remotecompose/issues/2280)) ([111b86a](https://github.com/yschimke/homeassistant-remotecompose/commit/111b86a2e72aabcb204b7be7725b9ea9c4ba9a72))


### Performance Improvements

* **wall:** measure only what changed when a page is laid out again ([#2279](https://github.com/yschimke/homeassistant-remotecompose/issues/2279)) ([5bf33cd](https://github.com/yschimke/homeassistant-remotecompose/commit/5bf33cd59669b3e3988a53db39ce08e649200870))

## [1.24.0](https://github.com/yschimke/homeassistant-remotecompose/compare/v1.23.0...v1.24.0) (2027-01-02)


### Features

* open every card's details on a tap, its series together ([#2269](https://github.com/yschimke/homeassistant-remotecompose/issues/2269)) ([22adbc7](https://github.com/yschimke/homeassistant-remotecompose/commit/22adbc74789058cf27509a1dbcea21401627da0e))
* **wall:** choose the best way to share a view out over a panel's screens ([#2272](https://github.com/yschimke/homeassistant-remotecompose/issues/2272)) ([304a39a](https://github.com/yschimke/homeassistant-remotecompose/commit/304a39a2fb58b5b130c0a7111b5bad670cb7290a))
* **wall:** estimate how fast other chips would draw the panel ([#2268](https://github.com/yschimke/homeassistant-remotecompose/issues/2268)) ([8295353](https://github.com/yschimke/homeassistant-remotecompose/commit/82953531bfe9db83021d7e7899bf0dafb5753f2f))
* **wall:** have the pages follow the finger that swipes ([#2273](https://github.com/yschimke/homeassistant-remotecompose/issues/2273)) ([ec72a27](https://github.com/yschimke/homeassistant-remotecompose/commit/ec72a277fff1564332e2ad4eadd65bd3306a0084))
* **wall:** have the simulator's data cache fetch ahead ([#2265](https://github.com/yschimke/homeassistant-remotecompose/issues/2265)) ([b5e34a0](https://github.com/yschimke/homeassistant-remotecompose/commit/b5e34a06b334bbe0571c5ec28ea4a5778b8b8455))
* **wall:** see a wall panel's screen and set it up from its device page and its own screen ([#2271](https://github.com/yschimke/homeassistant-remotecompose/issues/2271)) ([f8a5878](https://github.com/yschimke/homeassistant-remotecompose/commit/f8a5878b82023c8d2b3b8dab0981650d19c6a0e0))
* **wall:** switch dashboards from the panel's bar ([#2275](https://github.com/yschimke/homeassistant-remotecompose/issues/2275)) ([3c5c2cb](https://github.com/yschimke/homeassistant-remotecompose/commit/3c5c2cb25e56ecbd660b5ed50d8e97d5cd5fd864))


### Bug Fixes

* **wall:** a grid takes the rows it is drawn with, and headings stay ([#2274](https://github.com/yschimke/homeassistant-remotecompose/issues/2274)) ([d54762f](https://github.com/yschimke/homeassistant-remotecompose/commit/d54762fbe6f870e8f5ee339f3fb7b5ca270cb9cd))
* **wall:** keep the picture in place while the panel's memory is busy ([#2264](https://github.com/yschimke/homeassistant-remotecompose/issues/2264)) ([4a7a48f](https://github.com/yschimke/homeassistant-remotecompose/commit/4a7a48f2e5834e91e6a4ad3642a967308e831674))


### Performance Improvements

* **wall:** fetch the display's next rows ahead while the panel draws ([#2267](https://github.com/yschimke/homeassistant-remotecompose/issues/2267)) ([d246b53](https://github.com/yschimke/homeassistant-remotecompose/commit/d246b5399815105609f32aaf001004dc20cc2752))
* **wall:** keep the page that was just left ready to turn back to ([#2277](https://github.com/yschimke/homeassistant-remotecompose/issues/2277)) ([0ffbfcb](https://github.com/yschimke/homeassistant-remotecompose/commit/0ffbfcb109a118aaa93c05f44a89d14249bbed2c))
* **wall:** show and hide the bar without drawing the page again ([#2276](https://github.com/yschimke/homeassistant-remotecompose/issues/2276)) ([1c551ca](https://github.com/yschimke/homeassistant-remotecompose/commit/1c551ca104dafd307a747374c05569b7f711d4b0))

## [1.23.0](https://github.com/yschimke/homeassistant-remotecompose/compare/v1.22.0...v1.23.0) (2027-01-01)


### Features

* **assistant:** offer the phone's App Functions and App Search to Home Assistant ([#2245](https://github.com/yschimke/homeassistant-remotecompose/issues/2245)) ([be22e6a](https://github.com/yschimke/homeassistant-remotecompose/commit/be22e6adb7b8a117f0ef965c532b788bfd52245a))
* draw a text state's history as a coloured bar ([#2253](https://github.com/yschimke/homeassistant-remotecompose/issues/2253)) ([19f20b7](https://github.com/yschimke/homeassistant-remotecompose/commit/19f20b7be25cada9b40b758512e16c7c95d3e2b9))
* **wall:** find what annoys on a panel's screen, in the simulator and a debug build ([#2255](https://github.com/yschimke/homeassistant-remotecompose/issues/2255)) ([aea014d](https://github.com/yschimke/homeassistant-remotecompose/commit/aea014db50b5a9b709e67c6b51cfc52796c44382))
* **wall:** mark what is tapped on a wall panel at once ([#2258](https://github.com/yschimke/homeassistant-remotecompose/issues/2258)) ([eeba412](https://github.com/yschimke/homeassistant-remotecompose/commit/eeba412b5925d93e9e4ebcc2131169b1159da27a))
* **wall:** shift the simulated picture, and see late pictures after a swipe ([#2257](https://github.com/yschimke/homeassistant-remotecompose/issues/2257)) ([1a90a8c](https://github.com/yschimke/homeassistant-remotecompose/commit/1a90a8ce1f2db4139ab46e348948288e6c5b877a))


### Bug Fixes

* **cards:** keep the letters of a round thermostat's name whole where text is larger ([#2259](https://github.com/yschimke/homeassistant-remotecompose/issues/2259)) ([a6deeb1](https://github.com/yschimke/homeassistant-remotecompose/commit/a6deeb1a9008821d54ed2e2be7a5037cf56f585d))
* **cards:** move a thermostat's dial on the tap on Home Assistant dashboards ([#2251](https://github.com/yschimke/homeassistant-remotecompose/issues/2251)) ([d550fb6](https://github.com/yschimke/homeassistant-remotecompose/commit/d550fb63cd933af599d4e6e8b55080810d26ad0a))
* **wall:** count a mark on what is touched as the panel's answer ([#2261](https://github.com/yschimke/homeassistant-remotecompose/issues/2261)) ([c4a693d](https://github.com/yschimke/homeassistant-remotecompose/commit/c4a693df29df33f48ee4c495c0ec4baaef6a19c6))
* **wall:** don't ring a card for a moment when a swipe begins on it ([#2262](https://github.com/yschimke/homeassistant-remotecompose/issues/2262)) ([c0f82fc](https://github.com/yschimke/homeassistant-remotecompose/commit/c0f82fc136acc6f6abcb204486ceee0d874e449d))
* **wall:** keep the cards below a display stall where they are ([#2252](https://github.com/yschimke/homeassistant-remotecompose/issues/2252)) ([9478b48](https://github.com/yschimke/homeassistant-remotecompose/commit/9478b4840ad23f8e11de391279c92df040551097))
* **wall:** keep the cards below a display stall where they are, without moving good pictures ([#2260](https://github.com/yschimke/homeassistant-remotecompose/issues/2260)) ([2bd8c31](https://github.com/yschimke/homeassistant-remotecompose/commit/2bd8c314ffd2c69387c07c77d7b63e88e806c49c))
* **wall:** keep the display's place after something blocks the panel ([#2263](https://github.com/yschimke/homeassistant-remotecompose/issues/2263)) ([dc9eb37](https://github.com/yschimke/homeassistant-remotecompose/commit/dc9eb37447469faa6c86be6c6634e5325d3b14e1))
* **wall:** show a thermostat's new target at once on a wall panel ([#2249](https://github.com/yschimke/homeassistant-remotecompose/issues/2249)) ([3c7b1cc](https://github.com/yschimke/homeassistant-remotecompose/commit/3c7b1ccd1786c0c57386093712802cbc29cd427f))
* **wall:** start a picture again when it changes, and keep a PNG's see-through color ([#2248](https://github.com/yschimke/homeassistant-remotecompose/issues/2248)) ([ad8ef47](https://github.com/yschimke/homeassistant-remotecompose/commit/ad8ef47fb0809bda2e441aa4e992797696315ae9))


### Reverts

* keep the cards below a display stall where they are ([#2252](https://github.com/yschimke/homeassistant-remotecompose/issues/2252)) ([#2256](https://github.com/yschimke/homeassistant-remotecompose/issues/2256)) ([b5aa9e2](https://github.com/yschimke/homeassistant-remotecompose/commit/b5aa9e2da2a79196cc29e89e4206e4c1f3b6dd32))

## [1.22.0](https://github.com/yschimke/homeassistant-remotecompose/compare/v1.21.0...v1.22.0) (2027-01-01)


### Features

* **wall:** tell the design server how many pixels a panel's dp is ([#2242](https://github.com/yschimke/homeassistant-remotecompose/issues/2242)) ([61f582a](https://github.com/yschimke/homeassistant-remotecompose/commit/61f582a7a1ef83273816540344be1fc8ec7abaff))


### Bug Fixes

* **cards:** keep a card's needle on its dial in the web player ([#2236](https://github.com/yschimke/homeassistant-remotecompose/issues/2236)) ([34c50c6](https://github.com/yschimke/homeassistant-remotecompose/commit/34c50c665f01df37f49d3fd2e46f7ba5add7ac56))
* **wall:** draw pages that nest deeper, and list one that doesn't load ([#2235](https://github.com/yschimke/homeassistant-remotecompose/issues/2235)) ([dcf1fea](https://github.com/yschimke/homeassistant-remotecompose/commit/dcf1fead33344b4a01a299232f72816d6affa002))
* **wall:** know a touch from where and when it began, however long a frame takes ([#2233](https://github.com/yschimke/homeassistant-remotecompose/issues/2233)) ([c12261b](https://github.com/yschimke/homeassistant-remotecompose/commit/c12261bc08a67a1408e42d4ac4277116168b4285))
* **wall:** let the screen go before the panel's reports ([#2244](https://github.com/yschimke/homeassistant-remotecompose/issues/2244)) ([b32ab44](https://github.com/yschimke/homeassistant-remotecompose/commit/b32ab44da3eb1931ca317ad934101280bfc3e8a9))
* **wall:** show the pictures inside a design together ([#2238](https://github.com/yschimke/homeassistant-remotecompose/issues/2238)) ([fe19e64](https://github.com/yschimke/homeassistant-remotecompose/commit/fe19e64b5afe15d836b7f7a1c92662068dba810c))
* **wall:** write a log line a few bytes at a time, and say what made the rows slip ([#2237](https://github.com/yschimke/homeassistant-remotecompose/issues/2237)) ([fb2590e](https://github.com/yschimke/homeassistant-remotecompose/commit/fb2590eba73aadcdf6104ba24750f39414e3547c))
* **widget:** draw every card on Android 16 and 17 launchers as in the app, and test it ([#2231](https://github.com/yschimke/homeassistant-remotecompose/issues/2231)) ([266a07a](https://github.com/yschimke/homeassistant-remotecompose/commit/266a07aa58083a276e7d391a9395fe1cac642cdf))
* **widget:** draw logbook dates and placed picture elements, with rc-players 5.1.0 ([#2243](https://github.com/yschimke/homeassistant-remotecompose/issues/2243)) ([6c33038](https://github.com/yschimke/homeassistant-remotecompose/commit/6c330384853d7a5e792b4342b1d20d44076e304d))


### Performance Improvements

* **wall:** unpack pictures faster, and before their page is turned to ([#2246](https://github.com/yschimke/homeassistant-remotecompose/issues/2246)) ([131ae2e](https://github.com/yschimke/homeassistant-remotecompose/commit/131ae2e4e24578a14cfb4466aa1af51049e13605))

## [1.21.0](https://github.com/yschimke/homeassistant-remotecompose/compare/v1.20.0...v1.21.0) (2027-01-01)


### Features

* **app:** manage wall panels from the phone, web and desktop ([#2230](https://github.com/yschimke/homeassistant-remotecompose/issues/2230)) ([2d924ae](https://github.com/yschimke/homeassistant-remotecompose/commit/2d924aeb059d11a994c5e26e9f850619ecb3ec17))
* **wall:** fill a wall panel's screens with rich cards ([#2227](https://github.com/yschimke/homeassistant-remotecompose/issues/2227)) ([0914d41](https://github.com/yschimke/homeassistant-remotecompose/commit/0914d41a3639b76352b2ad29c02c9de2c849d7fa))
* **wall:** log which access point the wall panel joins ([#2224](https://github.com/yschimke/homeassistant-remotecompose/issues/2224)) ([335fdad](https://github.com/yschimke/homeassistant-remotecompose/commit/335fdad26a9afd3a4486b82b6f717608c9080110))
* **wall:** make each wall panel a device that automations can control ([#2225](https://github.com/yschimke/homeassistant-remotecompose/issues/2225)) ([d10ae80](https://github.com/yschimke/homeassistant-remotecompose/commit/d10ae80b5168365753465356bea741b85af871d1))


### Bug Fixes

* **cards:** keep a note's edge mark clear of its text on low-density screens ([#2228](https://github.com/yschimke/homeassistant-remotecompose/issues/2228)) ([4831ff2](https://github.com/yschimke/homeassistant-remotecompose/commit/4831ff2586fb3771092dfa330450bfac1c2e7bf3))
* **wall:** keep a gauge at its own height in ten card styles ([#2226](https://github.com/yschimke/homeassistant-remotecompose/issues/2226)) ([acc326d](https://github.com/yschimke/homeassistant-remotecompose/commit/acc326d35d3b7b7d395e39c4aa1f6c622deda0ea))
* **wall:** wait longer after each failure, also when the panel's report is answered ([#2232](https://github.com/yschimke/homeassistant-remotecompose/issues/2232)) ([abc7433](https://github.com/yschimke/homeassistant-remotecompose/commit/abc74332e37e05b00ed17bb7764189babe089585))

## [1.20.0](https://github.com/yschimke/homeassistant-remotecompose/compare/v1.19.0...v1.20.0) (2027-01-01)


### Features

* **wall:** keep the navigation bar on the wall panel's screen ([#2223](https://github.com/yschimke/homeassistant-remotecompose/issues/2223)) ([dbf9ef5](https://github.com/yschimke/homeassistant-remotecompose/commit/dbf9ef55e522623004f9c99c1ffb90ffcabe8e9e))
* **wall:** pick a card style on the wall panel itself ([#2209](https://github.com/yschimke/homeassistant-remotecompose/issues/2209)) ([eb74fd9](https://github.com/yschimke/homeassistant-remotecompose/commit/eb74fd95b20a9a23344f26f7a5f318038ef095fa))


### Bug Fixes

* **wall-panel:** bring the simulator's code cache closer to the panel's ([#2207](https://github.com/yschimke/homeassistant-remotecompose/issues/2207)) ([dfc782d](https://github.com/yschimke/homeassistant-remotecompose/commit/dfc782dbdf3dbdcef7912c1c9a0727c4cbc4301b))
* **wall-panel:** keep unread touches in the panel simulator ([#2211](https://github.com/yschimke/homeassistant-remotecompose/issues/2211)) ([7ecd514](https://github.com/yschimke/homeassistant-remotecompose/commit/7ecd514362aa866991e864902f8f8971cfa2f7d1))
* **wall-panel:** time one turn alone, and name the sample home's folder rightly ([#2214](https://github.com/yschimke/homeassistant-remotecompose/issues/2214)) ([3889d56](https://github.com/yschimke/homeassistant-remotecompose/commit/3889d5678ede12f6a25acf6075ac6eeef1883b86))
* **wall:** copy the picture to the display with the core by default ([#2219](https://github.com/yschimke/homeassistant-remotecompose/issues/2219)) ([a6486c3](https://github.com/yschimke/homeassistant-remotecompose/commit/a6486c3f28ce4e00eacdaae5dff89e769d217a7c))
* **wall:** keep a tapped card style that is already in use ([#2213](https://github.com/yschimke/homeassistant-remotecompose/issues/2213)) ([72f9c31](https://github.com/yschimke/homeassistant-remotecompose/commit/72f9c31ab5d74e4d35f73b5958f1fdfc3e48e0cb))
* **wall:** keep the picture on the panel while pages are saved ([#2220](https://github.com/yschimke/homeassistant-remotecompose/issues/2220)) ([89c7cc3](https://github.com/yschimke/homeassistant-remotecompose/commit/89c7cc3e5b46b9593d7cc3fa4d064696a6165245))
* **wall:** keep the screen going when a copy to it never ends ([#2218](https://github.com/yschimke/homeassistant-remotecompose/issues/2218)) ([5156bce](https://github.com/yschimke/homeassistant-remotecompose/commit/5156bce376623a5bcff5defbdeb8c9e413bc95e4))
* **wall:** show a screen again when it comes back to the list ([#2222](https://github.com/yschimke/homeassistant-remotecompose/issues/2222)) ([9bb6b51](https://github.com/yschimke/homeassistant-remotecompose/commit/9bb6b5117a36a3a7debdbae4b1d42527ba09591c))


### Performance Improvements

* **wall:** draw the wall panel's screens in about half the time ([#2216](https://github.com/yschimke/homeassistant-remotecompose/issues/2216)) ([f137991](https://github.com/yschimke/homeassistant-remotecompose/commit/f13799157dee4c82100e1d955eb7af512ec5a75a))
* **wall:** go through only the changed parts of a screen on the wall panel ([#2217](https://github.com/yschimke/homeassistant-remotecompose/issues/2217)) ([95ac7c1](https://github.com/yschimke/homeassistant-remotecompose/commit/95ac7c17c9c20da4064b93de891ec561e456946b))

## [1.19.0](https://github.com/yschimke/homeassistant-remotecompose/compare/v1.18.0...v1.19.0) (2026-12-31)


### Features

* **wall-panel:** show what a frame needs of the code cache, and simulate other boards ([#2206](https://github.com/yschimke/homeassistant-remotecompose/issues/2206)) ([eef9ef3](https://github.com/yschimke/homeassistant-remotecompose/commit/eef9ef394fab6b4f754da91453bc02932a14ea22))
* **wall:** draw a card's own design on a wall panel's shared screen ([#2201](https://github.com/yschimke/homeassistant-remotecompose/issues/2201)) ([70e989e](https://github.com/yschimke/homeassistant-remotecompose/commit/70e989e2c790f835299097482c428eabb0d0ab35))
* **wall:** offer the card styles that suit a wall panel first ([#2202](https://github.com/yschimke/homeassistant-remotecompose/issues/2202)) ([93340c5](https://github.com/yschimke/homeassistant-remotecompose/commit/93340c517b0c61c3ea898098129a22ddb387e9f0))
* **wall:** open the weather's details with a tap, and chart its readings ([#2196](https://github.com/yschimke/homeassistant-remotecompose/issues/2196)) ([1208d81](https://github.com/yschimke/homeassistant-remotecompose/commit/1208d81f451e0a92854c3e84ea14433ac1ca0743))
* **wall:** photos and saved pages on a wall panel ([#2198](https://github.com/yschimke/homeassistant-remotecompose/issues/2198)) ([c790978](https://github.com/yschimke/homeassistant-remotecompose/commit/c790978ce289a46ebbaf1cd812cb27792cd326fc))
* **wall:** see-through colours, tilted layers and cards that fit on the panel ([#2203](https://github.com/yschimke/homeassistant-remotecompose/issues/2203)) ([28a4301](https://github.com/yschimke/homeassistant-remotecompose/commit/28a43018c4699279723b28c9fdee324bb93e476d))
* **wall:** show where a wall panel can go after a tap on nothing ([#2197](https://github.com/yschimke/homeassistant-remotecompose/issues/2197)) ([43c6b27](https://github.com/yschimke/homeassistant-remotecompose/commit/43c6b27bbaa5cd51f38534d8a8402e90895cec59))
* **wall:** take designs of up to 512 KB on a wall panel ([#2204](https://github.com/yschimke/homeassistant-remotecompose/issues/2204)) ([68a492d](https://github.com/yschimke/homeassistant-remotecompose/commit/68a492dba96eafa8a0f42f4986de015ac866fc7a))


### Bug Fixes

* keep the LCARS and demo launcher icons whole in a circle ([#2199](https://github.com/yschimke/homeassistant-remotecompose/issues/2199)) ([8f0a60e](https://github.com/yschimke/homeassistant-remotecompose/commit/8f0a60ed58124e6ece4814d96c94373d27408ef2))
* **wall:** draw missing backgrounds and keep pages beside a large design ([#2205](https://github.com/yschimke/homeassistant-remotecompose/issues/2205)) ([24f1112](https://github.com/yschimke/homeassistant-remotecompose/commit/24f11121f0b2c3df7959fb4aa044f0dff2e3aec4))

## [1.18.0](https://github.com/yschimke/homeassistant-remotecompose/compare/v1.17.0...v1.18.0) (2026-12-30)


### Features

* give each device app its own launcher and watch widget ([#2180](https://github.com/yschimke/homeassistant-remotecompose/issues/2180)) ([8a0c023](https://github.com/yschimke/homeassistant-remotecompose/commit/8a0c0238d08c3323cbcc3050d845a2c86ea4e7b7))
* give the LCD, Nixie, Console and LCARS icons a themed version ([#2190](https://github.com/yschimke/homeassistant-remotecompose/issues/2190)) ([bf8fe03](https://github.com/yschimke/homeassistant-remotecompose/commit/bf8fe0395672da261a0a971a27460f4e725e81c4))
* set each card style in its own Google font ([#2188](https://github.com/yschimke/homeassistant-remotecompose/issues/2188)) ([4bf12e1](https://github.com/yschimke/homeassistant-remotecompose/commit/4bf12e15ded8f83a4413a886c642aa034b2b5ca3))
* show the printer's camera live on the Print Watch page ([#2186](https://github.com/yschimke/homeassistant-remotecompose/issues/2186)) ([cf2e2cf](https://github.com/yschimke/homeassistant-remotecompose/commit/cf2e2cf14b35c57404f73acbca9f70d8df7b66a5))
* **wall-panel:** draw everything larger ([#2192](https://github.com/yschimke/homeassistant-remotecompose/issues/2192)) ([45b2a6b](https://github.com/yschimke/homeassistant-remotecompose/commit/45b2a6b4844e5a7224883b1b5dec6c30d5d910aa))
* **wall-panel:** draw text larger than the rest ([#2194](https://github.com/yschimke/homeassistant-remotecompose/issues/2194)) ([ce78363](https://github.com/yschimke/homeassistant-remotecompose/commit/ce78363eca67e505eb1f7562100b7a29bc2a9a31))
* **wall-panel:** simulate the ESP32-S3 panel at the board's own pace ([#2184](https://github.com/yschimke/homeassistant-remotecompose/issues/2184)) ([bf1c0f2](https://github.com/yschimke/homeassistant-remotecompose/commit/bf1c0f23b8e54d25e17f8d15e1d7c65aa02d7387))
* **wall-panel:** write in Roboto, in the sizes and weights that cards use ([#2187](https://github.com/yschimke/homeassistant-remotecompose/issues/2187)) ([bc594d2](https://github.com/yschimke/homeassistant-remotecompose/commit/bc594d2cf1f4001590c14e8efc4d719685ae32ce))
* **wall:** fill a low screen, with a dial's buttons beside it ([#2193](https://github.com/yschimke/homeassistant-remotecompose/issues/2193)) ([7c7d6f8](https://github.com/yschimke/homeassistant-remotecompose/commit/7c7d6f894afe973941913a0e8c8b9d63343388b2))
* **wall:** open a card's details and history on a wall panel ([#2185](https://github.com/yschimke/homeassistant-remotecompose/issues/2185)) ([b5bd59c](https://github.com/yschimke/homeassistant-remotecompose/commit/b5bd59c3a874a1fec9e52abb91d26cacbab27941))


### Bug Fixes

* draw a person's own design in every card style ([#2181](https://github.com/yschimke/homeassistant-remotecompose/issues/2181)) ([0d505b6](https://github.com/yschimke/homeassistant-remotecompose/commit/0d505b6ae74598982404921c38a7d7380060d285))
* join the strongest access point on wall panels, and rejoin when nothing gets through ([#2182](https://github.com/yschimke/homeassistant-remotecompose/issues/2182)) ([03d3b9e](https://github.com/yschimke/homeassistant-remotecompose/commit/03d3b9efbaa051543d6df9a9575589fec8e9bf6a))
* live camera video comes back as soon as Home Assistant does ([#2183](https://github.com/yschimke/homeassistant-remotecompose/issues/2183)) ([e6c7e25](https://github.com/yschimke/homeassistant-remotecompose/commit/e6c7e25a46803c01d1789a33eca7b0de3ae8af06))
* make a card's own controls work on wall panels and web cards ([#2178](https://github.com/yschimke/homeassistant-remotecompose/issues/2178)) ([6faf0e0](https://github.com/yschimke/homeassistant-remotecompose/commit/6faf0e0c2ae60478473514f69f25c59c981e3485))
* **wall:** draw a printer's card, which names only its device ([#2189](https://github.com/yschimke/homeassistant-remotecompose/issues/2189)) ([7e16c02](https://github.com/yschimke/homeassistant-remotecompose/commit/7e16c0220b8839c9ec33bf70fdec270f91f92ba7))
* **wall:** show a left-out card at once when it can be drawn again ([#2191](https://github.com/yschimke/homeassistant-remotecompose/issues/2191)) ([a66e281](https://github.com/yschimke/homeassistant-remotecompose/commit/a66e281538ed8b9e378fa45e0a8a72f0bdbcd14b))

## [1.17.0](https://github.com/yschimke/homeassistant-remotecompose/compare/v1.16.0...v1.17.0) (2026-12-30)


### Features

* a Rust wall panel for the ESP32 ([#2151](https://github.com/yschimke/homeassistant-remotecompose/issues/2151)) ([c3db4aa](https://github.com/yschimke/homeassistant-remotecompose/commit/c3db4aaef32a07487cb849a45929a4deb5bb0afd))
* buttons to change page and dashboard in the terminal client ([#2174](https://github.com/yschimke/homeassistant-remotecompose/issues/2174)) ([5097cfb](https://github.com/yschimke/homeassistant-remotecompose/commit/5097cfb86842879bd4745112586c5007c4f8b72b))
* show dashboards live in a terminal ([#2161](https://github.com/yschimke/homeassistant-remotecompose/issues/2161)) ([487a5bd](https://github.com/yschimke/homeassistant-remotecompose/commit/487a5bd9effebb056389cee2931acd38293a46f5))


### Bug Fixes

* **deps:** update rust crate allocator-api2 to 0.4.0 ([#2158](https://github.com/yschimke/homeassistant-remotecompose/issues/2158)) ([30d61e5](https://github.com/yschimke/homeassistant-remotecompose/commit/30d61e5b043c68deb96e50df2d147c6005934c3b))
* **deps:** update rust crate embassy-sync to 0.9.0 ([#2159](https://github.com/yschimke/homeassistant-remotecompose/issues/2159)) ([ad728b7](https://github.com/yschimke/homeassistant-remotecompose/commit/ad728b73c342955877ea872d3ba4202e4ef55e3f))
* **deps:** update rust crate esp-alloc to 0.12.0 ([#2160](https://github.com/yschimke/homeassistant-remotecompose/issues/2160)) ([c2e87df](https://github.com/yschimke/homeassistant-remotecompose/commit/c2e87df8018192cac5de92fc4438725aef9f570e))
* **deps:** update rust crate esp-backtrace to v0.21.0 ([#2162](https://github.com/yschimke/homeassistant-remotecompose/issues/2162)) ([4e457bc](https://github.com/yschimke/homeassistant-remotecompose/commit/4e457bcccb65a3952c14082496cdf6d164519abc))
* **deps:** update rust crate esp-bootloader-esp-idf to 0.7.0 ([#2163](https://github.com/yschimke/homeassistant-remotecompose/issues/2163)) ([a7f0914](https://github.com/yschimke/homeassistant-remotecompose/commit/a7f09141e3c4c16aaeac0b891156322a144fc497))
* **deps:** update rust crate esp-hal to ~1.3.0 ([#2164](https://github.com/yschimke/homeassistant-remotecompose/issues/2164)) ([33f1a4c](https://github.com/yschimke/homeassistant-remotecompose/commit/33f1a4c9cca4a540c38d6c38bca61ff4c38e62c1))
* **deps:** update rust crate esp-println to 0.19.0 ([#2165](https://github.com/yschimke/homeassistant-remotecompose/issues/2165)) ([b51c9be](https://github.com/yschimke/homeassistant-remotecompose/commit/b51c9bed12cedfa0943f6e72ed6c9267046d1f07))
* **deps:** update rust crate esp-radio to v1.0.0-rc.0 ([#2157](https://github.com/yschimke/homeassistant-remotecompose/issues/2157)) ([3c4e3e6](https://github.com/yschimke/homeassistant-remotecompose/commit/3c4e3e6d2e9e19878ce38886802556730eb6a09f))
* **deps:** update rust crate miniz_oxide to 0.9 ([#2171](https://github.com/yschimke/homeassistant-remotecompose/issues/2171)) ([a59b612](https://github.com/yschimke/homeassistant-remotecompose/commit/a59b6122dfdece5c90e9ee7d8282013247dcf5d8))
* stop live camera video crashing the released app ([#2166](https://github.com/yschimke/homeassistant-remotecompose/issues/2166)) ([3cc469c](https://github.com/yschimke/homeassistant-remotecompose/commit/3cc469c7889d7888fde00d3663b4f1564040e46f))
* **wall-panel:** build again after two crate updates merged alone ([#2172](https://github.com/yschimke/homeassistant-remotecompose/issues/2172)) ([e1a1bbc](https://github.com/yschimke/homeassistant-remotecompose/commit/e1a1bbceff44b80b6813c6ca8bb307d1e88ee2c4))
* **wall-panel:** keep unbuilt dependency bumps out of the firmware ([#2167](https://github.com/yschimke/homeassistant-remotecompose/issues/2167)) ([bfe1330](https://github.com/yschimke/homeassistant-remotecompose/commit/bfe1330ccadc696f659488a55d19b0550c411271))

## [1.16.0](https://github.com/yschimke/homeassistant-remotecompose/compare/v1.15.0...v1.16.0) (2026-12-29)


### Features

* let wall panels use the public demo server ([#2154](https://github.com/yschimke/homeassistant-remotecompose/issues/2154)) ([dd3fdee](https://github.com/yschimke/homeassistant-remotecompose/commit/dd3fdeed38e274850b882df675984119bcd14827))
* optionally draw wall panels with ha.coo.ee's designs without the add-on ([#2152](https://github.com/yschimke/homeassistant-remotecompose/issues/2152)) ([2c9d591](https://github.com/yschimke/homeassistant-remotecompose/commit/2c9d5911922d61f4220c8cc9535517ceb4e936eb))


### Bug Fixes

* **design-server:** draw markdown and clock cards with their own words ([#2155](https://github.com/yschimke/homeassistant-remotecompose/issues/2155)) ([e103b06](https://github.com/yschimke/homeassistant-remotecompose/commit/e103b068c5a904aadce82ca88b91c3b06601c283))

## [1.15.0](https://github.com/yschimke/homeassistant-remotecompose/compare/v1.14.0...v1.15.0) (2026-12-29)


### Features

* save a picture from cameras that only stream live video ([#2148](https://github.com/yschimke/homeassistant-remotecompose/issues/2148)) ([899adc5](https://github.com/yschimke/homeassistant-remotecompose/commit/899adc5eea0622a435a34d33f2aa29d9fd4869dc))

## [1.14.0](https://github.com/yschimke/homeassistant-remotecompose/compare/v1.13.0...v1.14.0) (2026-12-28)


### Bug Fixes

* keep card text and icons readable in dark themes ([#2142](https://github.com/yschimke/homeassistant-remotecompose/issues/2142)) ([45a3889](https://github.com/yschimke/homeassistant-remotecompose/commit/45a3889392b80c17f5ff9a7a8139f7fd549c177b))

## [1.13.0](https://github.com/yschimke/homeassistant-remotecompose/compare/v1.12.0...v1.13.0) (2026-12-27)


### Features

* play live WebRTC cameras in the desktop app ([#2140](https://github.com/yschimke/homeassistant-remotecompose/issues/2140)) ([26014bb](https://github.com/yschimke/homeassistant-remotecompose/commit/26014bbbb3470f2910f0aa23ff5a42c6dde59f91))


### Bug Fixes

* keep brief reconnects quiet and explain them in bug reports ([#2139](https://github.com/yschimke/homeassistant-remotecompose/issues/2139)) ([191cc01](https://github.com/yschimke/homeassistant-remotecompose/commit/191cc017ecd87d362a2d263edf86a450fd167d36))
* open a card's link to a Home Assistant page on desktop ([#2138](https://github.com/yschimke/homeassistant-remotecompose/issues/2138)) ([5e60eb5](https://github.com/yschimke/homeassistant-remotecompose/commit/5e60eb5a003c23145ed2eefc686940239312b77f))

## [1.12.0](https://github.com/yschimke/homeassistant-remotecompose/compare/v1.11.0...v1.12.0) (2026-12-27)


### Features

* have the home's AI draw custom cards Terrazzo doesn't know ([#2126](https://github.com/yschimke/homeassistant-remotecompose/issues/2126)) ([44f1ec1](https://github.com/yschimke/homeassistant-remotecompose/commit/44f1ec131828da3138235f6b5d8e5c7fbeecf5b3))
* preview and use a home's own design of a custom card ([#2119](https://github.com/yschimke/homeassistant-remotecompose/issues/2119)) ([c3251ce](https://github.com/yschimke/homeassistant-remotecompose/commit/c3251ce793143da4ae01234c2b44a3c9d60f204a))
* tell the card-writing AI what looks wrong, and have it draw early ([#2133](https://github.com/yschimke/homeassistant-remotecompose/issues/2133)) ([47e8eae](https://github.com/yschimke/homeassistant-remotecompose/commit/47e8eae3f2f45ded9ddcdd3a22a24ce923ff3539))


### Bug Fixes

* keep the watch app's text from being cut off ([#2136](https://github.com/yschimke/homeassistant-remotecompose/issues/2136)) ([a841a94](https://github.com/yschimke/homeassistant-remotecompose/commit/a841a945e538eba28ba4dca1e0af14e208eda28f))
* restart the demo server only once Home Assistant has started ([#2131](https://github.com/yschimke/homeassistant-remotecompose/issues/2131)) ([6062a46](https://github.com/yschimke/homeassistant-remotecompose/commit/6062a46951ad3b2b22d8ac305a04cc516c468892))


### Performance Improvements

* refresh phone and Wear baseline profiles ([#2135](https://github.com/yschimke/homeassistant-remotecompose/issues/2135)) ([6f2191e](https://github.com/yschimke/homeassistant-remotecompose/commit/6f2191e5a8a71b25f96557486f7c4779484a14e9))

## [1.11.0](https://github.com/yschimke/homeassistant-remotecompose/compare/v1.10.0...v1.11.0) (2026-12-26)


### Features

* build custom cards' designs in the Card Designs add-on ([#2117](https://github.com/yschimke/homeassistant-remotecompose/issues/2117)) ([f750538](https://github.com/yschimke/homeassistant-remotecompose/commit/f7505384cb2dfe1b8fe1a052e7d3a631a4f13e59))
* draw custom cards from data-only adapters, House Plan first ([#2115](https://github.com/yschimke/homeassistant-remotecompose/issues/2115)) ([6b78a73](https://github.com/yschimke/homeassistant-remotecompose/commit/6b78a73a42d9f79992df3f6280a5d67a058f4158))
* draw the missing Home Assistant tile controls ([#2120](https://github.com/yschimke/homeassistant-remotecompose/issues/2120)) ([847d416](https://github.com/yschimke/homeassistant-remotecompose/commit/847d416e73c5d0c40881bd4e5b386ffdf72057f9))
* guide the chat's agent past its limits ([#2111](https://github.com/yschimke/homeassistant-remotecompose/issues/2111)) ([5971414](https://github.com/yschimke/homeassistant-remotecompose/commit/5971414f6d1efc7928b5fa5ae6200a522f036831))
* install Terrazzo on the demo server and keep it updated ([#2107](https://github.com/yschimke/homeassistant-remotecompose/issues/2107)) ([bb6bf04](https://github.com/yschimke/homeassistant-remotecompose/commit/bb6bf048542749c6c0f9c769533a6199cd419a8d))
* let agents send small edits to a dashboard ([#2094](https://github.com/yschimke/homeassistant-remotecompose/issues/2094)) ([8c9f762](https://github.com/yschimke/homeassistant-remotecompose/commit/8c9f76202481766ca45f11118ce687bd5f878aac))
* let other apps show Home Assistant cards with ha-embed ([#2096](https://github.com/yschimke/homeassistant-remotecompose/issues/2096)) ([23eb7d3](https://github.com/yschimke/homeassistant-remotecompose/commit/23eb7d3254c64c381c7d862a2ce523a16ab69b19))
* let Terrazzo's agent say what happened and what runs by itself ([#2116](https://github.com/yschimke/homeassistant-remotecompose/issues/2116)) ([5caa182](https://github.com/yschimke/homeassistant-remotecompose/commit/5caa182a9672b09f1c12b95f059415b05c5b5b87))
* let Terrazzo's setup lift an AI agent's limits ([#2099](https://github.com/yschimke/homeassistant-remotecompose/issues/2099)) ([f6b974b](https://github.com/yschimke/homeassistant-remotecompose/commit/f6b974b27cee38b359139cb21f57cd2a3e818a37))
* make first-time setup work without an agent or the integration ([#2095](https://github.com/yschimke/homeassistant-remotecompose/issues/2095)) ([adca3bc](https://github.com/yschimke/homeassistant-remotecompose/commit/adca3bc546f7cd9241e14abc06e0462080f4e1ed))
* match Home Assistant tile taps and tidy headings, thermostat, map and battery cards ([#2106](https://github.com/yschimke/homeassistant-remotecompose/issues/2106)) ([a787f32](https://github.com/yschimke/homeassistant-remotecompose/commit/a787f32c138f9ff2c0c9b53873d672e925de763e))
* offer one-page apps for WLED, printers, doors, music and batteries ([#2103](https://github.com/yschimke/homeassistant-remotecompose/issues/2103)) ([a0b733b](https://github.com/yschimke/homeassistant-remotecompose/commit/a0b733bdff2cacf855765293fa4d6e0c837e40d9))
* redesign the desktop window and show device details in the app ([#2091](https://github.com/yschimke/homeassistant-remotecompose/issues/2091)) ([e911340](https://github.com/yschimke/homeassistant-remotecompose/commit/e911340d8ad90127199969036bee99fc849ddaec))
* remove the demos from the app, and let its sign-in reach the demo server ([#2105](https://github.com/yschimke/homeassistant-remotecompose/issues/2105)) ([2ad6c38](https://github.com/yschimke/homeassistant-remotecompose/commit/2ad6c383a2956b5039101aa6554096c558fde8dc))
* talk or type to your home beside the dashboard, on desktop and phone ([#2114](https://github.com/yschimke/homeassistant-remotecompose/issues/2114)) ([4178856](https://github.com/yschimke/homeassistant-remotecompose/commit/41788568fa662e46c4f2b317907b9685df617d5f))
* **web:** draw cards with no design from their converters ([#2080](https://github.com/yschimke/homeassistant-remotecompose/issues/2080)) ([5ec0db8](https://github.com/yschimke/homeassistant-remotecompose/commit/5ec0db8386990ef8374c95ba01e9b7bb0749b2b0))
* **web:** keep Terrazzo's Wasmo server code in this repository ([#2084](https://github.com/yschimke/homeassistant-remotecompose/issues/2084)) ([5467045](https://github.com/yschimke/homeassistant-remotecompose/commit/54670457159d9280d8be38fb677212340a2b7aab))


### Bug Fixes

* colour an alarm by its state as Home Assistant does ([#2121](https://github.com/yschimke/homeassistant-remotecompose/issues/2121)) ([1307464](https://github.com/yschimke/homeassistant-remotecompose/commit/1307464d00c5d635bda6712f8a502c5b5324ec59))
* disable tile playback the media player doesn't support ([#2123](https://github.com/yschimke/homeassistant-remotecompose/issues/2123)) ([288ace4](https://github.com/yschimke/homeassistant-remotecompose/commit/288ace4d31ce8c234fa6941b59eebeb16e53f4b0))
* draw around a dashboard value of an unexpected kind ([#2088](https://github.com/yschimke/homeassistant-remotecompose/issues/2088)) ([077a9cc](https://github.com/yschimke/homeassistant-remotecompose/commit/077a9cc3d38b966fa3d0345d0025708682465437))
* finish the demo server's Terrazzo restart while GitHub is unreachable ([#2110](https://github.com/yschimke/homeassistant-remotecompose/issues/2110)) ([9c4e933](https://github.com/yschimke/homeassistant-remotecompose/commit/9c4e9332d2dd02c435fa015602fc703b6c5bd4fd))
* keep a tile's icon tap on its icon beside an inline feature ([#2108](https://github.com/yschimke/homeassistant-remotecompose/issues/2108)) ([039f5ca](https://github.com/yschimke/homeassistant-remotecompose/commit/039f5ca71e43ce8fb8cb52ec8b29382cabe4bdb8))
* let tile sliders drag on desktop and the web ([#2113](https://github.com/yschimke/homeassistant-remotecompose/issues/2113)) ([84720ae](https://github.com/yschimke/homeassistant-remotecompose/commit/84720aed273d690cdca5c5f6d74534bb948e5aee))
* show what is on to-do lists and calendars, and a draft's forecast ([#2093](https://github.com/yschimke/homeassistant-remotecompose/issues/2093)) ([f5c7a5e](https://github.com/yschimke/homeassistant-remotecompose/commit/f5c7a5e695748c0235f03d9f58765ec7a34129dc))
* sign in over http on desktop, and draw cards the same on phone, desktop and web ([#2102](https://github.com/yschimke/homeassistant-remotecompose/issues/2102)) ([3f000b9](https://github.com/yschimke/homeassistant-remotecompose/commit/3f000b94cb756899503a3eb62fdbe06796cc845c))
* **widget:** show the device's own state after a tap ([#2112](https://github.com/yschimke/homeassistant-remotecompose/issues/2112)) ([2b9deaf](https://github.com/yschimke/homeassistant-remotecompose/commit/2b9deafebba85d44eae44086eed11074968d9a37))

## [1.10.0](https://github.com/yschimke/homeassistant-remotecompose/compare/v1.9.0...v1.10.0) (2026-12-25)


### Features

* **car:** dashboards, controls and asking the home on Android Auto and Android Automotive ([#2067](https://github.com/yschimke/homeassistant-remotecompose/issues/2067)) ([658914f](https://github.com/yschimke/homeassistant-remotecompose/commit/658914f980c850878fcd9ad81facc2365940c737))
* make the TV app show the home's dashboards and ask its agent ([#2066](https://github.com/yschimke/homeassistant-remotecompose/issues/2066)) ([26b30be](https://github.com/yschimke/homeassistant-remotecompose/commit/26b30be73b31bd0a49d2eef9472654ec3ff16e5b))
* play WebRTC cameras live in the app ([#2078](https://github.com/yschimke/homeassistant-remotecompose/issues/2078)) ([4428042](https://github.com/yschimke/homeassistant-remotecompose/commit/4428042c8ee40cb54dd75d0e24dfd74e125707ea))
* quick prompts from the top of a dashboard, and a tidier agent chat ([#2064](https://github.com/yschimke/homeassistant-remotecompose/issues/2064)) ([39ee461](https://github.com/yschimke/homeassistant-remotecompose/commit/39ee4611ee4787102f9dfe6134e4b9ec478149bd))
* show a dashboard draft as a picture, with a link that needs no other server ([#2070](https://github.com/yschimke/homeassistant-remotecompose/issues/2070)) ([ac904db](https://github.com/yschimke/homeassistant-remotecompose/commit/ac904dbf0af63f6af18d971c0534bb3ba767bc25))
* show a live camera's latest frame on its widget, and refresh it on a tap ([#2079](https://github.com/yschimke/homeassistant-remotecompose/issues/2079)) ([d9b6ee8](https://github.com/yschimke/homeassistant-remotecompose/commit/d9b6ee81e3549f94b5968aafe169cc467247372b))


### Bug Fixes

* **deps:** update dependency com.google.zxing:core to v3.6.0 ([#2074](https://github.com/yschimke/homeassistant-remotecompose/issues/2074)) ([df86d41](https://github.com/yschimke/homeassistant-remotecompose/commit/df86d41fe423c256a44d9d2f02cb1bec5d3df14d))
* don't ask an agent that can't keep to the phone's controls lock ([#2075](https://github.com/yschimke/homeassistant-remotecompose/issues/2075)) ([d1688d8](https://github.com/yschimke/homeassistant-remotecompose/commit/d1688d8feb29139e7eed3c19ca82e897b20b6853))
* keep agent chats going past the first reply, and copy messages ([#2068](https://github.com/yschimke/homeassistant-remotecompose/issues/2068)) ([77f5b2a](https://github.com/yschimke/homeassistant-remotecompose/commit/77f5b2a7a665bc48442383aac0bc7c8067b6f5db))
* keep your place on the dashboard when a screen opens over it ([#2071](https://github.com/yschimke/homeassistant-remotecompose/issues/2071)) ([51f6de1](https://github.com/yschimke/homeassistant-remotecompose/commit/51f6de1b2adb4cb49cb10a54882b17f5bd32c2cc))

## [1.9.0](https://github.com/yschimke/homeassistant-remotecompose/compare/v1.8.0...v1.9.0) (2026-12-23)


### Features

* chat with your home from the launcher, by voice or in a bubble ([#2058](https://github.com/yschimke/homeassistant-remotecompose/issues/2058)) ([7b5c748](https://github.com/yschimke/homeassistant-remotecompose/commit/7b5c7489a945545c1e4d778446db8a1ed4325660))
* lay the built-in cards out for every widget size ([#2063](https://github.com/yschimke/homeassistant-remotecompose/issues/2063)) ([a0c7a13](https://github.com/yschimke/homeassistant-remotecompose/commit/a0c7a132f324178fac4b7db9aba1a3f3149fa5af))
* lay the round thermostat out for its widget, and fill the cell with any design ([#2060](https://github.com/yschimke/homeassistant-remotecompose/issues/2060)) ([5ef5e43](https://github.com/yschimke/homeassistant-remotecompose/commit/5ef5e43c040e898e4094f69235fd5c6795352837))


### Bug Fixes

* **web:** draw photo designs such as the garage door on web dashboards ([#2059](https://github.com/yschimke/homeassistant-remotecompose/issues/2059)) ([c5f77d2](https://github.com/yschimke/homeassistant-remotecompose/commit/c5f77d2f1c0ebef53cd7429c580583d2dfd847a4))

## [1.8.0](https://github.com/yschimke/homeassistant-remotecompose/compare/v1.7.0...v1.8.0) (2026-12-23)


### Features

* chart thermostats, lights and covers in history ([#2055](https://github.com/yschimke/homeassistant-remotecompose/issues/2055)) ([2a625d2](https://github.com/yschimke/homeassistant-remotecompose/commit/2a625d2f113f0561869aed08bd0ccad69e21fc19))
* find the home's public address and use it when away ([#2053](https://github.com/yschimke/homeassistant-remotecompose/issues/2053)) ([ec48c91](https://github.com/yschimke/homeassistant-remotecompose/commit/ec48c91871130d64acba45fea29c5bdc106a5758))
* open every dashboard section, with tabs to jump between them ([#2056](https://github.com/yschimke/homeassistant-remotecompose/issues/2056)) ([deaa243](https://github.com/yschimke/homeassistant-remotecompose/commit/deaa2430111fec922e21de3f2e024c669fd53318))


### Bug Fixes

* thermostat buttons move the dial at once and add up ([#2054](https://github.com/yschimke/homeassistant-remotecompose/issues/2054)) ([3d95212](https://github.com/yschimke/homeassistant-remotecompose/commit/3d95212287f4c1e5a81e14368232042e4089d2fa))

## [1.7.0](https://github.com/yschimke/homeassistant-remotecompose/compare/v1.6.0...v1.7.0) (2026-12-23)


### Features

* ask before a tap whose card has a `confirmation` ([#2049](https://github.com/yschimke/homeassistant-remotecompose/issues/2049)) ([df7f3d4](https://github.com/yschimke/homeassistant-remotecompose/commit/df7f3d419f5dc667e3bf1e4fb64c94ae0b2ac39e))
* draw real statistics in the statistics cards ([#2051](https://github.com/yschimke/homeassistant-remotecompose/issues/2051)) ([9b6f707](https://github.com/yschimke/homeassistant-remotecompose/commit/9b6f707da8be029831aafcbab58b74dffbaca836))
* honour card and section `visibility` in the app, on the web, the watch and wall displays ([#2049](https://github.com/yschimke/homeassistant-remotecompose/issues/2049)) ([df7f3d4](https://github.com/yschimke/homeassistant-remotecompose/commit/df7f3d419f5dc667e3bf1e4fb64c94ae0b2ac39e))
* one dashboard on the web, with confirmations and card visibility honoured ([#2049](https://github.com/yschimke/homeassistant-remotecompose/issues/2049)) ([2ee2de4](https://github.com/yschimke/homeassistant-remotecompose/commit/2ee2de4f0c21c8326f18093d36de96b936db9605))
* **web:** Home Assistant style cards take the active theme's colours ([#2050](https://github.com/yschimke/homeassistant-remotecompose/issues/2050)) ([df7f3d4](https://github.com/yschimke/homeassistant-remotecompose/commit/df7f3d419f5dc667e3bf1e4fb64c94ae0b2ac39e))
* **web:** one Terrazzo sidebar item, Drafts, shown only while a draft waits ([#2049](https://github.com/yschimke/homeassistant-remotecompose/issues/2049)) ([df7f3d4](https://github.com/yschimke/homeassistant-remotecompose/commit/df7f3d419f5dc667e3bf1e4fb64c94ae0b2ac39e))


### Bug Fixes

* **web:** the Remote Compose card loads private designs, and Home Assistant's own card stands in when a design can't draw ([#2049](https://github.com/yschimke/homeassistant-remotecompose/issues/2049)) ([df7f3d4](https://github.com/yschimke/homeassistant-remotecompose/commit/df7f3d419f5dc667e3bf1e4fb64c94ae0b2ac39e))

## [1.6.0](https://github.com/yschimke/homeassistant-remotecompose/compare/v1.5.0...v1.6.0) (2026-12-22)


### Features

* a drafts inbox, full-screen draft previews and links that open them ([#2047](https://github.com/yschimke/homeassistant-remotecompose/issues/2047)) ([9a300a8](https://github.com/yschimke/homeassistant-remotecompose/commit/9a300a89dc8c02c075e7f504023135eb39eb07a2))
* draw dashboard drafts with the home's current values, for an agent to show in chat ([#2044](https://github.com/yschimke/homeassistant-remotecompose/issues/2044)) ([3ef4685](https://github.com/yschimke/homeassistant-remotecompose/commit/3ef4685f0b9b3f31d0b54b143161353a92adf410))
* **integration:** let an agent apply a draft the person asked for unseen ([#2045](https://github.com/yschimke/homeassistant-remotecompose/issues/2045)) ([ba3cf1d](https://github.com/yschimke/homeassistant-remotecompose/commit/ba3cf1daa2e3113d42551dacb982b85dd5e8075f))
* record a phone session and replay it off the phone ([#2043](https://github.com/yschimke/homeassistant-remotecompose/issues/2043)) ([08fecde](https://github.com/yschimke/homeassistant-remotecompose/commit/08fecde4efd025d590d3d4bf4796166bdf32f243))


### Bug Fixes

* **play:** correct the privacy text, watch promotion and weekly checks ([#2048](https://github.com/yschimke/homeassistant-remotecompose/issues/2048)) ([cec57f5](https://github.com/yschimke/homeassistant-remotecompose/commit/cec57f588cc42148d6a5dc6ae6c4dfe0fbf6b7bb))
* **web:** keep a tile's state_content and own icon ([#2046](https://github.com/yschimke/homeassistant-remotecompose/issues/2046)) ([4a3aa85](https://github.com/yschimke/homeassistant-remotecompose/commit/4a3aa85dfae9bb89c61be9fd86db0429f6010968))
* **widget:** draw a design's layers as still images on the launcher ([#2042](https://github.com/yschimke/homeassistant-remotecompose/issues/2042)) ([8ed3ae6](https://github.com/yschimke/homeassistant-remotecompose/commit/8ed3ae60b44b97225d3d4e22483a3f86c6e76e07))
* **widget:** draw a moving garage door live, with its percentage ([#2040](https://github.com/yschimke/homeassistant-remotecompose/issues/2040)) ([8d829e8](https://github.com/yschimke/homeassistant-remotecompose/commit/8d829e8097528d0e3911e82ad3061077ac572903))

## [1.5.0](https://github.com/yschimke/homeassistant-remotecompose/compare/v1.4.0...v1.5.0) (2026-12-22)


### Features

* surface live UI Builder design publish refusals to users and agents ([#2035](https://github.com/yschimke/homeassistant-remotecompose/issues/2035)) ([7b376a6](https://github.com/yschimke/homeassistant-remotecompose/commit/7b376a660df431974cc90177eb99add7e38010ab))


### Bug Fixes

* declare the Wasm dashboard runtime dependency on js-joda directly ([#2037](https://github.com/yschimke/homeassistant-remotecompose/issues/2037)) ([49d870d](https://github.com/yschimke/homeassistant-remotecompose/commit/49d870d86ebedddc9e171e4824614b9ef0599cef))
* **widget:** flatten static graphics layers for launcher widgets ([#2038](https://github.com/yschimke/homeassistant-remotecompose/issues/2038)) ([beb32c7](https://github.com/yschimke/homeassistant-remotecompose/commit/beb32c79a0e11b18415b424516ab1a46d9a796e4))

## [1.4.0](https://github.com/yschimke/homeassistant-remotecompose/compare/v1.3.0...v1.4.0) (2026-12-21)


### Features

* **app:** add Refresh designs now button in Settings ([#2031](https://github.com/yschimke/homeassistant-remotecompose/issues/2031)) ([3aa9e0f](https://github.com/yschimke/homeassistant-remotecompose/commit/3aa9e0f0b2a984fd3db27ec80714bd3abc68cc40))
* default new Terrazzo MCP connections to dashboard drafts ([#2032](https://github.com/yschimke/homeassistant-remotecompose/issues/2032)) ([7cc1c89](https://github.com/yschimke/homeassistant-remotecompose/commit/7cc1c890b1dccbadc6ff90337188420753ebfa7a))
* guide desktop agent setup and suggest frequently used controls on Android ([#2033](https://github.com/yschimke/homeassistant-remotecompose/issues/2033)) ([c658020](https://github.com/yschimke/homeassistant-remotecompose/commit/c658020ef234b2504d640c7dd6fd1e726dc69a53))
* try dashboard improvements locally and connect external agents ([#2028](https://github.com/yschimke/homeassistant-remotecompose/issues/2028)) ([df3d6a7](https://github.com/yschimke/homeassistant-remotecompose/commit/df3d6a7a63f2d59e3fbd8a8b607a7f2382e5135e))


### Bug Fixes

* **design-server:** allow HaCellSize bindings in user templates ([#2034](https://github.com/yschimke/homeassistant-remotecompose/issues/2034)) ([09ec71f](https://github.com/yschimke/homeassistant-remotecompose/commit/09ec71f02c29b063c41e1f4338b4e892ccab882e))
* **design-server:** ignore untouched theme copies in compiler version check ([#2030](https://github.com/yschimke/homeassistant-remotecompose/issues/2030)) ([2ff44cf](https://github.com/yschimke/homeassistant-remotecompose/commit/2ff44cf6b0a1427886bc37eba033a072334bb55c))
* **design-server:** recompile unpinned UI Builder designs on compiler upgrade ([#2029](https://github.com/yschimke/homeassistant-remotecompose/issues/2029)) ([1b78dd1](https://github.com/yschimke/homeassistant-remotecompose/commit/1b78dd1d84f272ece8a3a947c7d76eab21b31d8e))
* keep history and more-info accessible on full-image cards ([#2024](https://github.com/yschimke/homeassistant-remotecompose/issues/2024)) ([82f98c4](https://github.com/yschimke/homeassistant-remotecompose/commit/82f98c4dd0c713a1f991ed33365dbd2e7501adee))

## [1.3.0](https://github.com/yschimke/homeassistant-remotecompose/compare/v1.2.0...v1.3.0) (2026-12-21)


### Features

* compile photo-with-controls UI Builder designs for the phone, responsive and live ([#2022](https://github.com/yschimke/homeassistant-remotecompose/issues/2022)) ([7dbe3b5](https://github.com/yschimke/homeassistant-remotecompose/commit/7dbe3b5ba204da1ca2332f993576153ce2f1fdc1))
* keep published design history, honour pins and let people revert ([#2020](https://github.com/yschimke/homeassistant-remotecompose/issues/2020)) ([eed114c](https://github.com/yschimke/homeassistant-remotecompose/commit/eed114cdfd7b9aaa5d113a1ad938bf9fff61d1aa))
* published UI Builder designs follow their edits, with no publish step ([#2016](https://github.com/yschimke/homeassistant-remotecompose/issues/2016)) ([81cb81f](https://github.com/yschimke/homeassistant-remotecompose/commit/81cb81fbfe146462c8cd7005d965ac7b1d6eacff))
* show the agent the app's screen, on a tap ([#2017](https://github.com/yschimke/homeassistant-remotecompose/issues/2017)) ([46b7b20](https://github.com/yschimke/homeassistant-remotecompose/commit/46b7b207f81b6914c3436ee8f57f0cbaf8d57339))


### Bug Fixes

* declare the ha-cards theme colours for Remote JSON export ([#2011](https://github.com/yschimke/homeassistant-remotecompose/issues/2011)) ([2c8893c](https://github.com/yschimke/homeassistant-remotecompose/commit/2c8893cf387df3342459ea55c7eb6160d9950ad6))
* draw a card's named design on its launcher widget ([#2018](https://github.com/yschimke/homeassistant-remotecompose/issues/2018)) ([5b31e1f](https://github.com/yschimke/homeassistant-remotecompose/commit/5b31e1fb9600c1838f4f6e8a5c2a5d4dd664339d))
* keep a named design's fixed columns whole on a widget and fall back from pixel exports ([#2019](https://github.com/yschimke/homeassistant-remotecompose/issues/2019)) ([aa75f39](https://github.com/yschimke/homeassistant-remotecompose/commit/aa75f39f801e966ab35fa5d40d3e7da4e7ae4e4d))
* preserve control effects and aligned scene bounds in overlay compiler ([#2023](https://github.com/yschimke/homeassistant-remotecompose/issues/2023)) ([c867c39](https://github.com/yschimke/homeassistant-remotecompose/commit/c867c39a4a4b69ae998833019a1a091ea8188ebd))
* publish UI Builder exports that read card theme colours, in each theme's own ([#2015](https://github.com/yschimke/homeassistant-remotecompose/issues/2015)) ([0ed0966](https://github.com/yschimke/homeassistant-remotecompose/commit/0ed096616d5dfad0df9e765c381e17d0c73163d6))
* share alarm panels and locks in a screen shown to the agent ([#2021](https://github.com/yschimke/homeassistant-remotecompose/issues/2021)) ([829884d](https://github.com/yschimke/homeassistant-remotecompose/commit/829884d4fb8f8046aa1e0c59ce8683a4532b65a7))

## [1.2.0](https://github.com/yschimke/homeassistant-remotecompose/compare/v1.1.0...v1.2.0) (2026-12-20)


### Features

* Android loads linked-account designs through Home Assistant ([#2010](https://github.com/yschimke/homeassistant-remotecompose/issues/2010)) ([95c2857](https://github.com/yschimke/homeassistant-remotecompose/commit/95c28570d0ce86e6f12b930c6e86ce617933f5c1))
* carry card session pictures by digest ([#2006](https://github.com/yschimke/homeassistant-remotecompose/issues/2006)) ([9edd07c](https://github.com/yschimke/homeassistant-remotecompose/commit/9edd07ce6dd2f4f61ec6245602be67271d79b3e4))
* Home Assistant fetches private card designs for every client ([#2009](https://github.com/yschimke/homeassistant-remotecompose/issues/2009)) ([7db2d50](https://github.com/yschimke/homeassistant-remotecompose/commit/7db2d50175a9259814aa36f15c1a4adf554d8845))
* show card design failures in the logs view and on the card ([#2001](https://github.com/yschimke/homeassistant-remotecompose/issues/2001)) ([f8984de](https://github.com/yschimke/homeassistant-remotecompose/commit/f8984de0e0a845971d57d451edc4a94da36e499d))
* working thermostat, humidifier and media controls on web and desktop ([#2002](https://github.com/yschimke/homeassistant-remotecompose/issues/2002)) ([043b574](https://github.com/yschimke/homeassistant-remotecompose/commit/043b5747d03225d4572f215fd54f7410b1078228))


### Bug Fixes

* make the Continue in Claude prompt stand on its own ([#2004](https://github.com/yschimke/homeassistant-remotecompose/issues/2004)) ([0a04fed](https://github.com/yschimke/homeassistant-remotecompose/commit/0a04fed44cf4d087180ada60659dafdf253ccdf7))
* notice a removed Card Designs add-on in Card Studio ([#2007](https://github.com/yschimke/homeassistant-remotecompose/issues/2007)) ([518c4aa](https://github.com/yschimke/homeassistant-remotecompose/commit/518c4aa8fa1f34568f28ed7e02aab70e62274085))
* seed Card Studio with a Remote Compose card's wrapped entity ([#2008](https://github.com/yschimke/homeassistant-remotecompose/issues/2008)) ([6a315a8](https://github.com/yschimke/homeassistant-remotecompose/commit/6a315a85c4edacd64790eec9ebb4eda9f6ca8972))

## [1.1.0](https://github.com/yschimke/homeassistant-remotecompose/compare/v1.0.0...v1.1.0) (2026-12-20)


### Features

* a roomier, chat-forward agent chat, docked or floating, with working cards on web and desktop ([#2000](https://github.com/yschimke/homeassistant-remotecompose/issues/2000)) ([878ea39](https://github.com/yschimke/homeassistant-remotecompose/commit/878ea39b0b0bdaf3c4fb50f421f175340784fc8a))
* apply an agent's draft from the dashboard chat ([#1988](https://github.com/yschimke/homeassistant-remotecompose/issues/1988)) ([d0ebea3](https://github.com/yschimke/homeassistant-remotecompose/commit/d0ebea3f0bde92b0d9544566176f24b69b0b5865))
* one menu entry per job on the dashboard ([#1982](https://github.com/yschimke/homeassistant-remotecompose/issues/1982)) ([465fc0e](https://github.com/yschimke/homeassistant-remotecompose/commit/465fc0e2f85f523776220b150594a7ebc66e8b39))
* opt-in card design diagnostics to analytics ([#1998](https://github.com/yschimke/homeassistant-remotecompose/issues/1998)) ([36abd65](https://github.com/yschimke/homeassistant-remotecompose/commit/36abd6569a5153848dda79718e5d49028342d335))
* the chat shows cards with working controls and A2UI's basic catalog ([#1990](https://github.com/yschimke/homeassistant-remotecompose/issues/1990)) ([011fb15](https://github.com/yschimke/homeassistant-remotecompose/commit/011fb15fc511d17ce0d8a6ffcfa9989d6bcb934c))


### Bug Fixes

* embed bitmaps a card draws in JVM card design captures ([#1997](https://github.com/yschimke/homeassistant-remotecompose/issues/1997)) ([d6eb726](https://github.com/yschimke/homeassistant-remotecompose/commit/d6eb726a08e09e7ea1bcb527fdd0fde0b993ce45))
* install named designs the HA add-on lacks from the account design server ([#1999](https://github.com/yschimke/homeassistant-remotecompose/issues/1999)) ([e8717d6](https://github.com/yschimke/homeassistant-remotecompose/commit/e8717d65e6dd821fe4df769070622eb8eb9dfa7b))

## [1.0.0](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.111...v1.0.0) (2026-12-20)


### Features

* an agent applies a dashboard draft when the person asks, once they have seen it ([#1983](https://github.com/yschimke/homeassistant-remotecompose/issues/1983)) ([2434b15](https://github.com/yschimke/homeassistant-remotecompose/commit/2434b15f9e4636694f0c6f8a001af4bd8413583f))
* guided setup for the Card Designs add-on and AI assistants ([#1968](https://github.com/yschimke/homeassistant-remotecompose/issues/1968)) ([bff9b7a](https://github.com/yschimke/homeassistant-remotecompose/commit/bff9b7a89fdd0890a7e34fa021aba5343aa2fc83))
* keep the Card Designs add-on current and point setup at our MCP server ([#1977](https://github.com/yschimke/homeassistant-remotecompose/issues/1977)) ([18412d0](https://github.com/yschimke/homeassistant-remotecompose/commit/18412d022665b62f2208fc0c8d023569fb58ffe3))
* tell agent sessions apart in the list, and end them from it ([#1984](https://github.com/yschimke/homeassistant-remotecompose/issues/1984)) ([e8b4f84](https://github.com/yschimke/homeassistant-remotecompose/commit/e8b4f84fe6fc85dcc51c81630228d3bb2423838f))


### Bug Fixes

* a failed Supervisor lookup leaves the add-on repair alone and retries ([#1979](https://github.com/yschimke/homeassistant-remotecompose/issues/1979)) ([490b2f3](https://github.com/yschimke/homeassistant-remotecompose/commit/490b2f3e8ad464d37d8391048f0b5e4f247fedbd))
* draw a dashboard card's private user: design, and keep a fallback tile's cover buttons ([#1985](https://github.com/yschimke/homeassistant-remotecompose/issues/1985)) ([a209131](https://github.com/yschimke/homeassistant-remotecompose/commit/a20913134c6f4abe4b38489f72c4213c577ce2ab))
* hand the owner a share link when their UI Builder design is private ([#1981](https://github.com/yschimke/homeassistant-remotecompose/issues/1981)) ([089aaf4](https://github.com/yschimke/homeassistant-remotecompose/commit/089aaf4cb21943ff91a93c3c7a3ffce81b126879))
* harden OAuth CSRF, LAN token policy, admin API gate, and CI workflows ([#1966](https://github.com/yschimke/homeassistant-remotecompose/issues/1966)) ([0f2cdc8](https://github.com/yschimke/homeassistant-remotecompose/commit/0f2cdc86c583e4142fb7e8e8085c812069c285bb))
* load the add-on editor's Wasm from ui.coo.ee, since ingress cuts it short ([#1972](https://github.com/yschimke/homeassistant-remotecompose/issues/1972)) ([724cf45](https://github.com/yschimke/homeassistant-remotecompose/commit/724cf4503ca9bf82b22593ab55e5277d462199ba))
* publish a design its owner made on ui.coo.ee ([#1974](https://github.com/yschimke/homeassistant-remotecompose/issues/1974)) ([67346b4](https://github.com/yschimke/homeassistant-remotecompose/commit/67346b421150fe7ef95bd8ab66f78ccfb327d1b1))
* read full multi-chunk response body in wall picture proxy ([#1976](https://github.com/yschimke/homeassistant-remotecompose/issues/1976)) ([f79f1e4](https://github.com/yschimke/homeassistant-remotecompose/commit/f79f1e42eddf0b9be5e4e48e634406bb81e22424))
* send the Card Designs add-on's nginx errors to its log ([#1970](https://github.com/yschimke/homeassistant-remotecompose/issues/1970)) ([17be90c](https://github.com/yschimke/homeassistant-remotecompose/commit/17be90cf40f1e0e0784a849beffb8efabe70ea40))
* send the token when fetching a design by key, and link UI Builder from the add-on ([#1969](https://github.com/yschimke/homeassistant-remotecompose/issues/1969)) ([a632a0a](https://github.com/yschimke/homeassistant-remotecompose/commit/a632a0aa55d891d69099a0370bd5fcdb0caed194))


### Performance Improvements

* refresh phone and Wear baseline profiles ([#1967](https://github.com/yschimke/homeassistant-remotecompose/issues/1967)) ([64a2cc5](https://github.com/yschimke/homeassistant-remotecompose/commit/64a2cc5e04e7b171e4599114a32f527002f8ca02))

## [0.1.111](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.110...v0.1.111) (2026-12-19)


### Features

* draw tile cover-open-close and expose draft render to HA MCP agents ([#1953](https://github.com/yschimke/homeassistant-remotecompose/issues/1953)) ([9198c68](https://github.com/yschimke/homeassistant-remotecompose/commit/9198c68d6456eccbd02fc8c2ef184bec69c4b483))
* let agents publish add-on card designs ([#1960](https://github.com/yschimke/homeassistant-remotecompose/issues/1960)) ([db08885](https://github.com/yschimke/homeassistant-remotecompose/commit/db08885a05041760af42eae9f8250201f631032c))
* offer thermostat pack designs to find_designs and wrap thermostat cards ([#1964](https://github.com/yschimke/homeassistant-remotecompose/issues/1964)) ([eee3be4](https://github.com/yschimke/homeassistant-remotecompose/commit/eee3be420a4659bcd6dfc858fe3cfc90867977f1))
* open a pull request's card designs in the app from a link ([#1955](https://github.com/yschimke/homeassistant-remotecompose/issues/1955)) ([c1cdf82](https://github.com/yschimke/homeassistant-remotecompose/commit/c1cdf824291a296b1234a7f21a91cea5c710bfa1))
* round thermostat dial with heating glow, eco leaf and humidity ([#1963](https://github.com/yschimke/homeassistant-remotecompose/issues/1963)) ([1e83efc](https://github.com/yschimke/homeassistant-remotecompose/commit/1e83efc1b478eb8be426b8c0e08839932d413d08))


### Bug Fixes

* **deps:** update rc-players to 4.16.0 ([#1952](https://github.com/yschimke/homeassistant-remotecompose/issues/1952)) ([90d65b6](https://github.com/yschimke/homeassistant-remotecompose/commit/90d65b6e7c0b2e0e98b1bbff15be4f7ba3e59180))
* open UI Builder under the add-on ingress root, not its panel entry ([#1958](https://github.com/yschimke/homeassistant-remotecompose/issues/1958)) ([8b4a039](https://github.com/yschimke/homeassistant-remotecompose/commit/8b4a039527bd892598af188e32520a8d5766a7f2))
* **terrazzo:** thread-safe panel sync, ToolResult returns and agent friction fixes ([#1954](https://github.com/yschimke/homeassistant-remotecompose/issues/1954)) ([1568781](https://github.com/yschimke/homeassistant-remotecompose/commit/1568781b764ec61760590b1fb64708e257527dfe))

## [0.1.110](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.109...v0.1.110) (2026-12-18)


### Features

* **ha-cards:** Remote JSON recipes for cards, rows and readings ([#1950](https://github.com/yschimke/homeassistant-remotecompose/issues/1950)) ([0491f01](https://github.com/yschimke/homeassistant-remotecompose/commit/0491f01449b53d4be1348d946a52ddfe32035fbc))
* **ha-cards:** Remote JSON recipes for the catalog's components ([#1949](https://github.com/yschimke/homeassistant-remotecompose/issues/1949)) ([5703b54](https://github.com/yschimke/homeassistant-remotecompose/commit/5703b5462eda3ad7b85a25cd7537d16c257e7c12))
* restore sign-in from the restore key's largeBlob ([#1943](https://github.com/yschimke/homeassistant-remotecompose/issues/1943)) ([8bdfec7](https://github.com/yschimke/homeassistant-remotecompose/commit/8bdfec7e86ed9b4d35fb81fd78331a25035734cd))
* run the benchmark build's demo mode over a loopback Home Assistant ([#1940](https://github.com/yschimke/homeassistant-remotecompose/issues/1940)) ([c313018](https://github.com/yschimke/homeassistant-remotecompose/commit/c3130185f2fac089640408c07170fe5dea4dde6c))


### Bug Fixes

* **card-designs:** draw previews at one fixed instant ([#1948](https://github.com/yschimke/homeassistant-remotecompose/issues/1948)) ([9f6e2cb](https://github.com/yschimke/homeassistant-remotecompose/commit/9f6e2cbf7d3bbb87dfeee25bed5005b1d879733b))
* **ci:** prune card design preview channels whose pull request closed ([#1947](https://github.com/yschimke/homeassistant-remotecompose/issues/1947)) ([5c365d8](https://github.com/yschimke/homeassistant-remotecompose/commit/5c365d89bc10a0b6d04825f4915e6aeeb26b2181))
* **deps:** update compose-ai-tools ([#1916](https://github.com/yschimke/homeassistant-remotecompose/issues/1916)) ([df1245d](https://github.com/yschimke/homeassistant-remotecompose/commit/df1245d674482498f0b8b1e9fd7ea4a37306a8a1))
* **deps:** update compose-ai-tools to v2.110.1 ([#1935](https://github.com/yschimke/homeassistant-remotecompose/issues/1935)) ([9a15a10](https://github.com/yschimke/homeassistant-remotecompose/commit/9a15a10a06015fec614a58c5c3680d1930d33473))
* **deps:** update compose-preview-server to 3.216.0 ([#1934](https://github.com/yschimke/homeassistant-remotecompose/issues/1934)) ([dd4cd9f](https://github.com/yschimke/homeassistant-remotecompose/commit/dd4cd9ff4ae2f96ced38c7f158c69d3781ff8df5))
* **deps:** update compose-preview-server to 3.217.0 ([#1946](https://github.com/yschimke/homeassistant-remotecompose/issues/1946)) ([eaf818b](https://github.com/yschimke/homeassistant-remotecompose/commit/eaf818bc7c4b7ee7fdcf540e3eddbe555138035a))
* **deps:** update dependency firebase-admin to v14.7.0 ([#1945](https://github.com/yschimke/homeassistant-remotecompose/issues/1945)) ([f728c10](https://github.com/yschimke/homeassistant-remotecompose/commit/f728c10e9edcafb66e0cd30cc7c62e9c61b59a37))
* **deps:** update dependency firebase-functions to v7.4.1 ([#1944](https://github.com/yschimke/homeassistant-remotecompose/issues/1944)) ([b46033d](https://github.com/yschimke/homeassistant-remotecompose/commit/b46033da4eb4f4b9379b8fc8cc2dafef4eaeb05f))
* **deps:** update Remote Compose to 1.0.0-alpha26 and Glance Wear to 1.0.0-alpha25 ([#1951](https://github.com/yschimke/homeassistant-remotecompose/issues/1951)) ([09f4601](https://github.com/yschimke/homeassistant-remotecompose/commit/09f46017b73d57d37133bbcbe08789cdc648f131))
* **design-server:** run a UI Builder server that bundles the catalog's runtime ([#1932](https://github.com/yschimke/homeassistant-remotecompose/issues/1932)) ([5308559](https://github.com/yschimke/homeassistant-remotecompose/commit/5308559bd0d11bf636064f02a61f0da35e4f726e))
* listen for package memory budgets and calibrate the phone's background budget ([#1938](https://github.com/yschimke/homeassistant-remotecompose/issues/1938)) ([99bae3f](https://github.com/yschimke/homeassistant-remotecompose/commit/99bae3fe72e25245972d885a1953687efe5d9af4))


### Performance Improvements

* raise the phone's memory budget to 176 MB from a real-server calibration ([#1939](https://github.com/yschimke/homeassistant-remotecompose/issues/1939)) ([cdc98d3](https://github.com/yschimke/homeassistant-remotecompose/commit/cdc98d351bd848573a3e26580cf6c1304e83215b))

## [0.1.109](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.108...v0.1.109) (2026-12-13)


### Features

* log MemoryBudgetManager over-budget events with exponential backoff ([#1914](https://github.com/yschimke/homeassistant-remotecompose/issues/1914)) ([aed91a1](https://github.com/yschimke/homeassistant-remotecompose/commit/aed91a1d12cee837fd2458bab84b20490f02769c))
* **wear:** resolve home network names through the phone ([#1902](https://github.com/yschimke/homeassistant-remotecompose/issues/1902)) ([9dd6f57](https://github.com/yschimke/homeassistant-remotecompose/commit/9dd6f57fbe475370bf728f7d70d75157d868b38f))


### Bug Fixes

* **ci:** repair the plugin, design-server and Wear benchmark checks ([#1931](https://github.com/yschimke/homeassistant-remotecompose/issues/1931)) ([4099665](https://github.com/yschimke/homeassistant-remotecompose/commit/40996651d9dfda6a7b48d08387a3f3f7e04f13aa))
* **deps:** update coil to v3.7.0 ([#1912](https://github.com/yschimke/homeassistant-remotecompose/issues/1912)) ([12e4d17](https://github.com/yschimke/homeassistant-remotecompose/commit/12e4d17644eecd39f31e385ea73149508bf4b7ca))
* **deps:** update dependency com.google.firebase:firebase-bom to v35.3.0 ([#1922](https://github.com/yschimke/homeassistant-remotecompose/issues/1922)) ([a1dddc9](https://github.com/yschimke/homeassistant-remotecompose/commit/a1dddc956aad75bcdbfcd17cc9d5ee1cf86a389c))
* **deps:** update dependency ee.schimke.composeai:compose-preview-daemon-bom to v3.30.3 ([#1913](https://github.com/yschimke/homeassistant-remotecompose/issues/1913)) ([aa9bc04](https://github.com/yschimke/homeassistant-remotecompose/commit/aa9bc04182ffdb2d00ffe0ac571c0acc97fa030f))
* **deps:** update dependency ee.schimke.composeai:compose-preview-ui-builder-bom to v3.164.0 ([#1917](https://github.com/yschimke/homeassistant-remotecompose/issues/1917)) ([3645bae](https://github.com/yschimke/homeassistant-remotecompose/commit/3645bae29baadd69f5101a5e258a35d8a6fd057d))
* **deps:** update dependency firebase-admin to v14.6.0 ([#1918](https://github.com/yschimke/homeassistant-remotecompose/issues/1918)) ([dd25bb3](https://github.com/yschimke/homeassistant-remotecompose/commit/dd25bb39d86907f1b6f2ad86f9a3d20651722276))


### Performance Improvements

* declare release-only perceptible and background memory budgets ([#1911](https://github.com/yschimke/homeassistant-remotecompose/issues/1911)) ([b878b01](https://github.com/yschimke/homeassistant-remotecompose/commit/b878b01134fa22b4897cb4ba2aa0dec6323d4c57))
* respond to Android 18 soft-limit trims, MemoryBudgetManager, and UI-stop cache cleanup ([#1906](https://github.com/yschimke/homeassistant-remotecompose/issues/1906)) ([9e2fc22](https://github.com/yschimke/homeassistant-remotecompose/commit/9e2fc22de78268d92203a1bee47ea6354cc7d3cd))

## [0.1.108](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.107...v0.1.108) (2026-12-07)


### Bug Fixes

* **deps:** update compose-ai-tools ([#1840](https://github.com/yschimke/homeassistant-remotecompose/issues/1840)) ([9081eb4](https://github.com/yschimke/homeassistant-remotecompose/commit/9081eb4d275e320755343bf90d6e9d9dc2a8b13f))
* **deps:** update compose-ai-tools ([#1843](https://github.com/yschimke/homeassistant-remotecompose/issues/1843)) ([b597278](https://github.com/yschimke/homeassistant-remotecompose/commit/b597278b4cbd3c2f95a30372262c179bc759b553))
* **deps:** update compose-ai-tools ([#1899](https://github.com/yschimke/homeassistant-remotecompose/issues/1899)) ([ebffa7e](https://github.com/yschimke/homeassistant-remotecompose/commit/ebffa7eff29139fa6894f3ea6a8124f4f5c67700))
* **deps:** update compose-ai-tools to v2.105.0 ([#1839](https://github.com/yschimke/homeassistant-remotecompose/issues/1839)) ([ad87a09](https://github.com/yschimke/homeassistant-remotecompose/commit/ad87a09278383bef867653f37c8289943947f4e6))
* **deps:** update dependency androidx.compose:compose-bom-alpha to v2026.12.00 ([#1874](https://github.com/yschimke/homeassistant-remotecompose/issues/1874)) ([41c84c6](https://github.com/yschimke/homeassistant-remotecompose/commit/41c84c6bf4ed65ca28a68f629f148fe7a614c4a7))
* **deps:** update dependency androidx.xr.glimmer:glimmer to v1.0.0-alpha23 ([#1869](https://github.com/yschimke/homeassistant-remotecompose/issues/1869)) ([75fa1a6](https://github.com/yschimke/homeassistant-remotecompose/commit/75fa1a60ee0b995765a694eca79d620047f1c7d1))
* **deps:** update dependency ee.schimke.composeai:compose-ai-tools-bom to v2.108.1 ([#1865](https://github.com/yschimke/homeassistant-remotecompose/issues/1865)) ([0a097d1](https://github.com/yschimke/homeassistant-remotecompose/commit/0a097d1cde0f44ef29b9f1b5651dbf64c302c70e))
* **deps:** update dependency ee.schimke.composeai:compose-preview-contracts-bom to v3.48.0 ([#1866](https://github.com/yschimke/homeassistant-remotecompose/issues/1866)) ([5baaa3f](https://github.com/yschimke/homeassistant-remotecompose/commit/5baaa3f482a94291ad0b727ff0b0078bb2bf7b42))
* **deps:** update dependency ee.schimke.composeai:compose-preview-daemon-bom to v3.30.0 ([#1857](https://github.com/yschimke/homeassistant-remotecompose/issues/1857)) ([82e1a04](https://github.com/yschimke/homeassistant-remotecompose/commit/82e1a0489a4eee461cd797573f92a6a907b29c41))
* **deps:** update dependency ee.schimke.composeai:compose-preview-daemon-bom to v3.30.2 ([#1887](https://github.com/yschimke/homeassistant-remotecompose/issues/1887)) ([f533d84](https://github.com/yschimke/homeassistant-remotecompose/commit/f533d84e2195b37f2957b3b6dc2eae25cdd83e59))
* **deps:** update dependency ee.schimke.composeai:compose-preview-ui-builder-bom to v3.162.0 ([#1867](https://github.com/yschimke/homeassistant-remotecompose/issues/1867)) ([67cb24c](https://github.com/yschimke/homeassistant-remotecompose/commit/67cb24c42f6f722b7506e747bacd35c8fe00c144))
* **deps:** update kotlin to v2.5.0 ([#1864](https://github.com/yschimke/homeassistant-remotecompose/issues/1864)) ([a7cdeb5](https://github.com/yschimke/homeassistant-remotecompose/commit/a7cdeb5c8a098b3827635f9bfc3a04f43fd210c9))
* **deps:** update ktfmt.gradle to v0.29.0 ([#1837](https://github.com/yschimke/homeassistant-remotecompose/issues/1837)) ([1340d81](https://github.com/yschimke/homeassistant-remotecompose/commit/1340d8104ecd7140414fc5214dcdbdd898f14c3e))
* **deps:** update ktor to v3.6.2 ([#1812](https://github.com/yschimke/homeassistant-remotecompose/issues/1812)) ([7cc72b8](https://github.com/yschimke/homeassistant-remotecompose/commit/7cc72b8cc0067feda6e7cbce4fcf855c67bd406c))
* **deps:** update metro to v1.6.1 ([#1870](https://github.com/yschimke/homeassistant-remotecompose/issues/1870)) ([f375074](https://github.com/yschimke/homeassistant-remotecompose/commit/f375074b6387e7b74668d393fef052b518bbbd40))
* **deps:** update mockserver to v9.4.1 ([#1859](https://github.com/yschimke/homeassistant-remotecompose/issues/1859)) ([0d3555a](https://github.com/yschimke/homeassistant-remotecompose/commit/0d3555a9cda737415c2f0235a164a3ca2a095bc6))
* **tv,app:** fix TV kiosk layout, live availability, preview labels, and cover button clipping ([#1895](https://github.com/yschimke/homeassistant-remotecompose/issues/1895)) ([7cddc0a](https://github.com/yschimke/homeassistant-remotecompose/commit/7cddc0a00b323272b3a2ff0710edd042afc340d0))

## [0.1.107](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.106...v0.1.107) (2026-11-25)


### Features

* dashboard chat with Home Assistant's own agent; drop other model paths ([#1809](https://github.com/yschimke/homeassistant-remotecompose/issues/1809)) ([35992fc](https://github.com/yschimke/homeassistant-remotecompose/commit/35992fc4450e7e0a317ac02a033b27b50582e5b2))


### Bug Fixes

* **deps:** update dependency ee.schimke.composeai:compose-preview-ui-builder-bom to v3.160.0 ([#1804](https://github.com/yschimke/homeassistant-remotecompose/issues/1804)) ([c42888e](https://github.com/yschimke/homeassistant-remotecompose/commit/c42888e3a3b0e35e3e76143d72c731b0328c22b6))
* **design-server:** keep only recently used PR channels in memory ([#1806](https://github.com/yschimke/homeassistant-remotecompose/issues/1806)) ([e60ed6b](https://github.com/yschimke/homeassistant-remotecompose/commit/e60ed6b4c39b3edd22c814c834da8c7b6bff4df0))

## [0.1.106](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.105...v0.1.106) (2026-11-25)


### Features

* draw a draft with sample states when no app has drawn it yet ([#1799](https://github.com/yschimke/homeassistant-remotecompose/issues/1799)) ([a07bb54](https://github.com/yschimke/homeassistant-remotecompose/commit/a07bb549387f9399e3be93448b84e700eb6e9842))


### Bug Fixes

* **deps:** update compose-ai-tools ([#1800](https://github.com/yschimke/homeassistant-remotecompose/issues/1800)) ([7071d50](https://github.com/yschimke/homeassistant-remotecompose/commit/7071d50c5b9a7a67cf4823870b18912026fde2df))
* **deps:** update dependency ee.schimke.composeai:compose-preview-ui-builder-bom to v3.158.0 ([#1772](https://github.com/yschimke/homeassistant-remotecompose/issues/1772)) ([47dc1a8](https://github.com/yschimke/homeassistant-remotecompose/commit/47dc1a832799095223823e156d8ef2b8b5ef6925))

## [0.1.105](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.104...v0.1.105) (2026-11-24)


### Features

* adopt Wear Expressive motion and migrate sign-in and widget inputs to TextFieldState ([#1778](https://github.com/yschimke/homeassistant-remotecompose/issues/1778)) ([f4d83fa](https://github.com/yschimke/homeassistant-remotecompose/commit/f4d83fa6b3b64d99019040bf12210cb0d0ebdd3a))
* dashboard agent reuses warm conversations, reads house notes, reports progress and can be cancelled ([#1789](https://github.com/yschimke/homeassistant-remotecompose/issues/1789)) ([8c992e2](https://github.com/yschimke/homeassistant-remotecompose/commit/8c992e247d0a83ba7f9c333e1a4705739d6d004a))
* modernize Navigation 3 back stack, Material 3 Expressive host theme, and lifecycle collection ([#1767](https://github.com/yschimke/homeassistant-remotecompose/issues/1767)) ([7b596ba](https://github.com/yschimke/homeassistant-remotecompose/commit/7b596ba302696b21685b457c60000d11404ea787))


### Bug Fixes

* dashboard agent finds designs by word, drafts in fewer calls, retries busy providers ([#1775](https://github.com/yschimke/homeassistant-remotecompose/issues/1775)) ([a0caaf5](https://github.com/yschimke/homeassistant-remotecompose/commit/a0caaf556e2150cd92f8ac7f7445064b7c66a41f))
* **deps:** update compose-ai-tools ([#1782](https://github.com/yschimke/homeassistant-remotecompose/issues/1782)) ([ce35d4f](https://github.com/yschimke/homeassistant-remotecompose/commit/ce35d4f0b9d12882633dba5367e702e9844eded0))
* **deps:** update dependency ee.schimke.composeai:compose-preview-contracts-bom to v3.47.0 ([#1780](https://github.com/yschimke/homeassistant-remotecompose/issues/1780)) ([9d57b5a](https://github.com/yschimke/homeassistant-remotecompose/commit/9d57b5a342325f53a1e36d28c67277e3711e5b65))
* **deps:** update dependency ee.schimke.composeai:compose-preview-daemon-bom to v3.29.1 ([#1779](https://github.com/yschimke/homeassistant-remotecompose/issues/1779)) ([c59fb7e](https://github.com/yschimke/homeassistant-remotecompose/commit/c59fb7eb959f5c7d53497f6f742befcd339bfb57))
* **deps:** update dependency ee.schimke.composeai:compose-preview-ui-builder-bom to v3.157.0 ([#1768](https://github.com/yschimke/homeassistant-remotecompose/issues/1768)) ([180fe6f](https://github.com/yschimke/homeassistant-remotecompose/commit/180fe6f989592de7651c6255e795ab6b626d9300))
* dispatch widget DISABLED and RESTORED broadcasts off the main thread ([#1791](https://github.com/yschimke/homeassistant-remotecompose/issues/1791)) ([e8d9ce2](https://github.com/yschimke/homeassistant-remotecompose/commit/e8d9ce2d6b1a086f6b3530f83ac3031d25cf81f9))
* **ha-cards-catalog:** declare card-surface as a builtin so the published templates validate ([#1787](https://github.com/yschimke/homeassistant-remotecompose/issues/1787)) ([c44cff6](https://github.com/yschimke/homeassistant-remotecompose/commit/c44cff6115b761169dbfd8eba00f4669e3cdab65))
* hide the screen being navigated away from while it fades out ([#1786](https://github.com/yschimke/homeassistant-remotecompose/issues/1786)) ([119df7a](https://github.com/yschimke/homeassistant-remotecompose/commit/119df7a4731c0ec3097dc31ed8e2db6ff8b5d6b1))
* leave a template's named colors out of a pack's contract inputs ([#1797](https://github.com/yschimke/homeassistant-remotecompose/issues/1797)) ([1a236db](https://github.com/yschimke/homeassistant-remotecompose/commit/1a236db3bcc02d2c9be19f3b11f061111f277f39))
* preserve cancellation, use OkHttp on JVM, add WS keepalive, bound FCM wakes ([#1776](https://github.com/yschimke/homeassistant-remotecompose/issues/1776)) ([3d2599e](https://github.com/yschimke/homeassistant-remotecompose/commit/3d2599e9825fd8acf53af26ee625026ffaaeaee8))
* refuse a one-call draft built from a stale dashboard read ([#1781](https://github.com/yschimke/homeassistant-remotecompose/issues/1781)) ([345796c](https://github.com/yschimke/homeassistant-remotecompose/commit/345796cd28d9b62a252af66037cd80747c6a92eb))
* refuse entity_id bindings, group find_designs by device, and publish pack contracts ([#1796](https://github.com/yschimke/homeassistant-remotecompose/issues/1796)) ([68ba2da](https://github.com/yschimke/homeassistant-remotecompose/commit/68ba2dac6a6250455e12dfc619c981a016e1dfa0))

## [0.1.104](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.103...v0.1.104) (2026-11-24)


### Bug Fixes

* **deps:** update dependency ee.schimke.composeai:compose-preview-ui-builder-bom to v3.156.0 ([#1764](https://github.com/yschimke/homeassistant-remotecompose/issues/1764)) ([fd1746f](https://github.com/yschimke/homeassistant-remotecompose/commit/fd1746ff2d43d9f181a618eb0d0ddeb64c14370c))
* re-render actions attribute changes and sync panel view route ([#1761](https://github.com/yschimke/homeassistant-remotecompose/issues/1761)) ([e785746](https://github.com/yschimke/homeassistant-remotecompose/commit/e785746f8c528f470d25e7487f2449f375d69e74))

## [0.1.103](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.102...v0.1.103) (2026-11-23)


### Features

* **ha:** promote hidden or selected dashboards to top-level Terrazzo sidebar panels ([#1756](https://github.com/yschimke/homeassistant-remotecompose/issues/1756)) ([da4d17e](https://github.com/yschimke/homeassistant-remotecompose/commit/da4d17e7c9fdb471eb0859c4b474cfffa5d120f9))
* hide unmapped semantic action buttons via Remote Compose visibility ([#1759](https://github.com/yschimke/homeassistant-remotecompose/issues/1759)) ([7ecb8f5](https://github.com/yschimke/homeassistant-remotecompose/commit/7ecb8f51b1fca8727c7e9dab03dfaac462ecbd4a))


### Bug Fixes

* **app-ui:** apply recipes to direct templates and preserve semantic action targets ([#1752](https://github.com/yschimke/homeassistant-remotecompose/issues/1752)) ([bccac62](https://github.com/yschimke/homeassistant-remotecompose/commit/bccac62730e9279aff4410546438c26c29c9e303))
* **deps:** update dependency ee.schimke.composeai:compose-preview-ui-builder-bom to v3.154.0 ([#1751](https://github.com/yschimke/homeassistant-remotecompose/issues/1751)) ([82403da](https://github.com/yschimke/homeassistant-remotecompose/commit/82403da6ab0a20552407168454fef2014b3882ea))
* **deps:** update dependency ee.schimke.composeai:compose-preview-ui-builder-bom to v3.155.0 ([#1755](https://github.com/yschimke/homeassistant-remotecompose/issues/1755)) ([be45cc9](https://github.com/yschimke/homeassistant-remotecompose/commit/be45cc9c437dc245481656235b3a71a1d8391cbe))

## [0.1.102](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.101...v0.1.102) (2026-11-23)


### Features

* **agent:** guide administrators to set up the dashboard agent ([#1745](https://github.com/yschimke/homeassistant-remotecompose/issues/1745)) ([6fa72ec](https://github.com/yschimke/homeassistant-remotecompose/commit/6fa72ec5f7ab59351ad2232eca79ac82e18d81cb))
* support multi-entity semantic device bindings, actions, and same-origin templates ([#1748](https://github.com/yschimke/homeassistant-remotecompose/issues/1748)) ([c97059e](https://github.com/yschimke/homeassistant-remotecompose/commit/c97059e640ba6fac0ced527601e86bf66c6f64c4))


### Bug Fixes

* **deps:** update dependency ee.schimke.composeai:compose-preview-ui-builder-bom to v3.153.0 ([#1750](https://github.com/yschimke/homeassistant-remotecompose/issues/1750)) ([e05d3db](https://github.com/yschimke/homeassistant-remotecompose/commit/e05d3db460c6d3cce708ec01aa6553948c01134c))
* **deps:** update dependency ee.schimke.composeai:rc-players-bom to v3.12.1 ([#1629](https://github.com/yschimke/homeassistant-remotecompose/issues/1629)) ([3f7fb79](https://github.com/yschimke/homeassistant-remotecompose/commit/3f7fb7976546c38c6e0f22dd9d5ec3db89d2c884))

## [0.1.101](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.100...v0.1.101) (2026-11-23)


### Features

* **agent:** Home Assistant's own conversation agents answer edit sessions ([#1733](https://github.com/yschimke/homeassistant-remotecompose/issues/1733)) ([0038722](https://github.com/yschimke/homeassistant-remotecompose/commit/003872277d15f8dd7be977bff603f4b01bc07a05))
* **agent:** the dashboard tools as a Home Assistant LLM API ([#1729](https://github.com/yschimke/homeassistant-remotecompose/issues/1729)) ([617ee57](https://github.com/yschimke/homeassistant-remotecompose/commit/617ee570af052698dae41cddd18d69b9f04d468f))
* **design-server:** agent session tools to learn what to build and see a draft ([#1734](https://github.com/yschimke/homeassistant-remotecompose/issues/1734)) ([bdcc111](https://github.com/yschimke/homeassistant-remotecompose/commit/bdcc11195b70d4a0325e13371460059f8340789b))
* **design:** publish the device packs and let the dashboard agent use them ([#1727](https://github.com/yschimke/homeassistant-remotecompose/issues/1727)) ([c39dda2](https://github.com/yschimke/homeassistant-remotecompose/commit/c39dda2736614cfdb0f70b2f7a7c7cd50d6461e8))
* **designs:** publish the garage door's Material 3 and the thermostat pack designs ([#1740](https://github.com/yschimke/homeassistant-remotecompose/issues/1740)) ([81e9301](https://github.com/yschimke/homeassistant-remotecompose/commit/81e930116748f019dfec09dffccbed876d3c2942))
* **device-packs:** build the device packs as a Livery catalog ([#1735](https://github.com/yschimke/homeassistant-remotecompose/issues/1735)) ([edb34fa](https://github.com/yschimke/homeassistant-remotecompose/commit/edb34fa424e25ba2573f3bc99ab790dc040ba382))


### Bug Fixes

* **app-ui:** run device-pack entity actions and binding recipes on desktop and Wasm ([#1742](https://github.com/yschimke/homeassistant-remotecompose/issues/1742)) ([bca066e](https://github.com/yschimke/homeassistant-remotecompose/commit/bca066e8787b20c841e4957a76da2bf30ebfd507))
* **deps:** update dependency ee.schimke.composeai:compose-preview-contracts-bom to v3.46.0 ([#1730](https://github.com/yschimke/homeassistant-remotecompose/issues/1730)) ([1d3df2d](https://github.com/yschimke/homeassistant-remotecompose/commit/1d3df2dd2a59a0eafc79e633e6aa9dabe8bcd52d))
* **deps:** update dependency ee.schimke.composeai:compose-preview-ui-builder-bom to v3.149.0 ([#1731](https://github.com/yschimke/homeassistant-remotecompose/issues/1731)) ([bdfeebb](https://github.com/yschimke/homeassistant-remotecompose/commit/bdfeebb688e7847cec1c8b02a1c9afd89bafb8d3))
* **deps:** update dependency ee.schimke.composeai:compose-preview-ui-builder-bom to v3.150.0 ([#1741](https://github.com/yschimke/homeassistant-remotecompose/issues/1741)) ([150f4c3](https://github.com/yschimke/homeassistant-remotecompose/commit/150f4c3d2dbcefb5150fe317de7e2fdbb00aa443))
* **deps:** update dependency ee.schimke.composeai:compose-preview-ui-builder-bom to v3.151.0 ([#1744](https://github.com/yschimke/homeassistant-remotecompose/issues/1744)) ([b9f3faf](https://github.com/yschimke/homeassistant-remotecompose/commit/b9f3faf9c6b504bbb078702ffcbf3475c96e2716))
* **design-server:** render_dashboard draws a remote-compose card in its card_style ([#1736](https://github.com/yschimke/homeassistant-remotecompose/issues/1736)) ([1fa68a5](https://github.com/yschimke/homeassistant-remotecompose/commit/1fa68a5b56a409d5a837474fc090ee37c146d2c6))
* **tile:** bind a cover tile's state line so its design shows "Open" ([#1738](https://github.com/yschimke/homeassistant-remotecompose/issues/1738)) ([c084e63](https://github.com/yschimke/homeassistant-remotecompose/commit/c084e6397c8c967bbc79957ef9b464c76233dd58))

## [0.1.100](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.99...v0.1.100) (2026-11-22)


### Features

* **design:** device packs for a garage door opener and a thermostat ([#1720](https://github.com/yschimke/homeassistant-remotecompose/issues/1720)) ([61bea78](https://github.com/yschimke/homeassistant-remotecompose/commit/61bea782053253231c947d0fe7d6969979c47103))
* **design:** Livery contracts for the cover and climate device packs ([#1721](https://github.com/yschimke/homeassistant-remotecompose/issues/1721)) ([5edc572](https://github.com/yschimke/homeassistant-remotecompose/commit/5edc572ded5b02e4b3cc54471e4617e0aed2d920))
* **design:** render the device packs, with a real garage door and wall thermostat ([#1724](https://github.com/yschimke/homeassistant-remotecompose/issues/1724)) ([e554bad](https://github.com/yschimke/homeassistant-remotecompose/commit/e554bad3779c1ef6a394a1e849f46c7db6aad304))


### Bug Fixes

* **deps:** update dependency ee.schimke.composeai:compose-preview-daemon-bom to v3.29.0 ([#1726](https://github.com/yschimke/homeassistant-remotecompose/issues/1726)) ([4b54116](https://github.com/yschimke/homeassistant-remotecompose/commit/4b54116ddae70238825e1880cd121d1bed8f36ff))
* **deps:** update dependency ee.schimke.composeai:compose-preview-ui-builder-bom to v3.148.0 ([#1723](https://github.com/yschimke/homeassistant-remotecompose/issues/1723)) ([66caa9d](https://github.com/yschimke/homeassistant-remotecompose/commit/66caa9dd0fa57f2fd51b7f972479e1142b46470e))

## [0.1.99](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.98...v0.1.99) (2026-11-22)


### Features

* built-in dashboard agent in the Terrazzo integration ([#1689](https://github.com/yschimke/homeassistant-remotecompose/issues/1689)) ([1cec407](https://github.com/yschimke/homeassistant-remotecompose/commit/1cec407324d831c52ecc3aa77e5ab73825958a73))
* **design-server:** run agent sessions on Livery's session relay ([#1707](https://github.com/yschimke/homeassistant-remotecompose/issues/1707)) ([70383f7](https://github.com/yschimke/homeassistant-remotecompose/commit/70383f72e92ccc04ea20b457c1a105c161339177))
* info endpoints, integration status in Settings, TerrazzoSession ([#1709](https://github.com/yschimke/homeassistant-remotecompose/issues/1709)) ([e5cfd4c](https://github.com/yschimke/homeassistant-remotecompose/commit/e5cfd4c310e46376921300439bb8d9cac4fabb49))
* LiveHaSession gates Terrazzo calls on the terrazzo/info handshake ([#1708](https://github.com/yschimke/homeassistant-remotecompose/issues/1708)) ([e3967f9](https://github.com/yschimke/homeassistant-remotecompose/commit/e3967f9702fa89e32e1ed55a83e2b27db01ef4d6))
* **lovelace:** suggest Remote Compose cards in Home Assistant's card picker ([#1710](https://github.com/yschimke/homeassistant-remotecompose/issues/1710)) ([cb4e8ce](https://github.com/yschimke/homeassistant-remotecompose/commit/cb4e8ce751ac443909f6bd942230c285b4aa2c78))
* play published Wear OS watch faces as cards ([#1661](https://github.com/yschimke/homeassistant-remotecompose/issues/1661)) ([40278ca](https://github.com/yschimke/homeassistant-remotecompose/commit/40278ca3b959b78057a972f75dd62e07508f046e))
* restore sign-in on a new phone via Restore Credentials ([#1636](https://github.com/yschimke/homeassistant-remotecompose/issues/1636)) ([0c742ae](https://github.com/yschimke/homeassistant-remotecompose/commit/0c742aed7d1b080b2bb364c6a509105ac576e9f2))
* show the agent's steps in the chat and @-mention cards and entities ([#1700](https://github.com/yschimke/homeassistant-remotecompose/issues/1700)) ([27a545f](https://github.com/yschimke/homeassistant-remotecompose/commit/27a545fecaa5896b6252cabb3ee55953e3a27875))
* terrazzo/info handshake, desktop offline cache, common demo house, Quest on terrazzo-core ([#1705](https://github.com/yschimke/homeassistant-remotecompose/issues/1705)) ([5991e89](https://github.com/yschimke/homeassistant-remotecompose/commit/5991e89ef15a286b86a0c886d7169e8e511e5382))


### Bug Fixes

* agent chat keeps Use it in reach and names the agent and cards plainly ([#1694](https://github.com/yschimke/homeassistant-remotecompose/issues/1694)) ([845ae07](https://github.com/yschimke/homeassistant-remotecompose/commit/845ae078eccf8b6c55bbca88e5ae3fee08e3d6f2))
* **deps:** rc-players 3.12.0, compose-ai-tools 2.103.0 and Robolectric 4.18.1 ([#1717](https://github.com/yschimke/homeassistant-remotecompose/issues/1717)) ([0fa4e7d](https://github.com/yschimke/homeassistant-remotecompose/commit/0fa4e7d79eddd16c56daa91b9085db67ef6a4c5a))
* **deps:** update androidx ([#1654](https://github.com/yschimke/homeassistant-remotecompose/issues/1654)) ([933f702](https://github.com/yschimke/homeassistant-remotecompose/commit/933f70222925079a69ba86bdac6838580969f3fe))
* **deps:** update androidx ([#1663](https://github.com/yschimke/homeassistant-remotecompose/issues/1663)) ([08e760f](https://github.com/yschimke/homeassistant-remotecompose/commit/08e760f0c750d6cf2274149775e703f71d84a7b9))
* **deps:** update androidx-compose ([#1667](https://github.com/yschimke/homeassistant-remotecompose/issues/1667)) ([19ad3d9](https://github.com/yschimke/homeassistant-remotecompose/commit/19ad3d962a2c9cd48e93cbe8256eedc919027e38))
* **deps:** update androidx-wear to v1.7.2 ([#1664](https://github.com/yschimke/homeassistant-remotecompose/issues/1664)) ([35a900c](https://github.com/yschimke/homeassistant-remotecompose/commit/35a900cd7c8a4bd2c143d6e099d6c65b4dd333f1))
* **deps:** update compose-ai-tools ([#1634](https://github.com/yschimke/homeassistant-remotecompose/issues/1634)) ([44ddd91](https://github.com/yschimke/homeassistant-remotecompose/commit/44ddd91ae5c876cb56e6080e6215b9e8a43a5d07))
* **deps:** update compose-ai-tools ([#1640](https://github.com/yschimke/homeassistant-remotecompose/issues/1640)) ([5658f3d](https://github.com/yschimke/homeassistant-remotecompose/commit/5658f3db6f450cf9224e9309e823fd35dd23351c))
* **deps:** update compose-ai-tools ([#1644](https://github.com/yschimke/homeassistant-remotecompose/issues/1644)) ([1ebf6cd](https://github.com/yschimke/homeassistant-remotecompose/commit/1ebf6cdd5f0f1fe2af18a212e0c20f10b3fd28a0))
* **deps:** update compose-ai-tools ([#1648](https://github.com/yschimke/homeassistant-remotecompose/issues/1648)) ([4e238f3](https://github.com/yschimke/homeassistant-remotecompose/commit/4e238f38fc13e0a0a876ea39f173c1ff4ff60eb0))
* **deps:** update compose-ai-tools ([#1650](https://github.com/yschimke/homeassistant-remotecompose/issues/1650)) ([73e93f4](https://github.com/yschimke/homeassistant-remotecompose/commit/73e93f4cdb26638e0881d278f8319707325eefc9))
* **deps:** update compose-ai-tools ([#1655](https://github.com/yschimke/homeassistant-remotecompose/issues/1655)) ([0bbecd6](https://github.com/yschimke/homeassistant-remotecompose/commit/0bbecd68f1410c3afe0fa4f9f6e1364f28a84931))
* **deps:** update compose-ai-tools ([#1660](https://github.com/yschimke/homeassistant-remotecompose/issues/1660)) ([6c993b7](https://github.com/yschimke/homeassistant-remotecompose/commit/6c993b7147ab5baa0232a2d726654fdcb24a4395))
* **deps:** update compose-ai-tools ([#1672](https://github.com/yschimke/homeassistant-remotecompose/issues/1672)) ([86a0ab6](https://github.com/yschimke/homeassistant-remotecompose/commit/86a0ab6ee181401a23a2ea39154b01c4631c9614))
* **deps:** update compose-multiplatform to v1.13.0-rc01 ([#1651](https://github.com/yschimke/homeassistant-remotecompose/issues/1651)) ([0d40b69](https://github.com/yschimke/homeassistant-remotecompose/commit/0d40b69dfb2892f7c6a0535538f150b0edf06332))
* **deps:** update dependency ch.qos.logback:logback-classic to v1.6.8 ([#1665](https://github.com/yschimke/homeassistant-remotecompose/issues/1665)) ([c280421](https://github.com/yschimke/homeassistant-remotecompose/commit/c2804219672c28f96dd1a5458c969045e1c1108a))
* **deps:** update dependency ee.schimke.composeai:compose-preview-contracts-bom to v3.44.0 ([#1668](https://github.com/yschimke/homeassistant-remotecompose/issues/1668)) ([5fb227f](https://github.com/yschimke/homeassistant-remotecompose/commit/5fb227f32ef2c50e83f4bc015a9223ea49097fc4))
* **deps:** update dependency ee.schimke.composeai:compose-preview-contracts-bom to v3.45.0 ([#1686](https://github.com/yschimke/homeassistant-remotecompose/issues/1686)) ([1740edd](https://github.com/yschimke/homeassistant-remotecompose/commit/1740edd440968535f3414f464c139b74d45047ec))
* **deps:** update dependency ee.schimke.composeai:compose-preview-daemon-bom to v3.28.1 ([#1673](https://github.com/yschimke/homeassistant-remotecompose/issues/1673)) ([8facee5](https://github.com/yschimke/homeassistant-remotecompose/commit/8facee5f969c6b70520658f8095e37df64bf38ad))
* **deps:** update dependency ee.schimke.composeai:compose-preview-daemon-bom to v3.28.2 ([#1698](https://github.com/yschimke/homeassistant-remotecompose/issues/1698)) ([2bd7557](https://github.com/yschimke/homeassistant-remotecompose/commit/2bd755703023b72782899f5d4a89d13676d9a386))
* **deps:** update dependency ee.schimke.composeai:compose-preview-ui-builder-bom to v3.131.0 ([#1645](https://github.com/yschimke/homeassistant-remotecompose/issues/1645)) ([91b3bf9](https://github.com/yschimke/homeassistant-remotecompose/commit/91b3bf9caf8b640fb05ad84a0d8c4d929b800030))
* **deps:** update dependency ee.schimke.composeai:compose-preview-ui-builder-bom to v3.134.0 ([#1656](https://github.com/yschimke/homeassistant-remotecompose/issues/1656)) ([a455555](https://github.com/yschimke/homeassistant-remotecompose/commit/a455555d740d3884fe06386619627e41157c6165))
* **deps:** update dependency ee.schimke.composeai:compose-preview-ui-builder-bom to v3.139.0 ([#1669](https://github.com/yschimke/homeassistant-remotecompose/issues/1669)) ([d3ff1a5](https://github.com/yschimke/homeassistant-remotecompose/commit/d3ff1a5df38bf730940de6f30291c1bf8555604b))
* **deps:** update dependency ee.schimke.composeai:compose-preview-ui-builder-bom to v3.141.0 ([#1674](https://github.com/yschimke/homeassistant-remotecompose/issues/1674)) ([e9357e1](https://github.com/yschimke/homeassistant-remotecompose/commit/e9357e1b3e212c95113fb8013fa699065276d135))
* **deps:** update dependency ee.schimke.composeai:compose-preview-ui-builder-bom to v3.143.0 ([#1681](https://github.com/yschimke/homeassistant-remotecompose/issues/1681)) ([a032d23](https://github.com/yschimke/homeassistant-remotecompose/commit/a032d235adbf33c2587a1d500db3776063a3c820))
* **deps:** update dependency ee.schimke.composeai:compose-preview-ui-builder-bom to v3.144.0 ([#1690](https://github.com/yschimke/homeassistant-remotecompose/issues/1690)) ([3f7304d](https://github.com/yschimke/homeassistant-remotecompose/commit/3f7304d1ed1d9504a3cadc3e62e3859b52098601))
* **deps:** update dependency ee.schimke.composeai:compose-preview-ui-builder-bom to v3.146.0 ([#1714](https://github.com/yschimke/homeassistant-remotecompose/issues/1714)) ([44948ed](https://github.com/yschimke/homeassistant-remotecompose/commit/44948edd7e8af62660faf9aff2769e82de0a2335))
* **deps:** update dependency ee.schimke.composeai:compose-preview-ui-builder-bom to v3.147.0 ([#1718](https://github.com/yschimke/homeassistant-remotecompose/issues/1718)) ([7c3f9ac](https://github.com/yschimke/homeassistant-remotecompose/commit/7c3f9ac61bd6ed7866554ad0843be604760b49f9))
* **deps:** update mockserver to v9.4.0 ([#1682](https://github.com/yschimke/homeassistant-remotecompose/issues/1682)) ([fe7c670](https://github.com/yschimke/homeassistant-remotecompose/commit/fe7c670708b50f5ad4c99735691b2c2989b62924))
* **deps:** update remote-compose ([#1666](https://github.com/yschimke/homeassistant-remotecompose/issues/1666)) ([052972d](https://github.com/yschimke/homeassistant-remotecompose/commit/052972d27de021222cce41a086a25453ded66abb))
* **design:** rank device designs by scope, not by field count ([#1716](https://github.com/yschimke/homeassistant-remotecompose/issues/1716)) ([26e8e86](https://github.com/yschimke/homeassistant-remotecompose/commit/26e8e8663a0d28ceb52c24b6cbe4bd55ad12259a))
* **lovelace:** suggest only designs for the entity's domain, and preload the index ([#1713](https://github.com/yschimke/homeassistant-remotecompose/issues/1713)) ([1e1a870](https://github.com/yschimke/homeassistant-remotecompose/commit/1e1a8705e8f0c8d3e05f683873e7ac1e7151d9e3))

## [0.1.98](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.97...v0.1.98) (2026-11-16)


### Bug Fixes

* **deps:** update compose-ai-tools ([#1627](https://github.com/yschimke/homeassistant-remotecompose/issues/1627)) ([3f2a149](https://github.com/yschimke/homeassistant-remotecompose/commit/3f2a149040f2a1baa3c9c4fac43225d275e2838a))
* **deps:** update dependency ee.schimke.composeai:compose-preview-daemon-bom to v3.28.0 ([#1625](https://github.com/yschimke/homeassistant-remotecompose/issues/1625)) ([d720c57](https://github.com/yschimke/homeassistant-remotecompose/commit/d720c5708004b58bf9e877a36bdbd6baa859a716))
* **deps:** update dependency ee.schimke.composeai:rc-players-bom to v3.5.3 ([#1628](https://github.com/yschimke/homeassistant-remotecompose/issues/1628)) ([c5f62ff](https://github.com/yschimke/homeassistant-remotecompose/commit/c5f62ff4e56a8ce95326a318d81b1bbc31ec657f))

## [0.1.97](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.96...v0.1.97) (2026-11-15)


### Bug Fixes

* every card plays in the Compose player, with no AndroidX fallback ([#1620](https://github.com/yschimke/homeassistant-remotecompose/issues/1620)) ([c685ce5](https://github.com/yschimke/homeassistant-remotecompose/commit/c685ce54a21c9fca62086f72973d7feb47685ba2))

## [0.1.96](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.95...v0.1.96) (2026-11-14)


### Features

* a settings dashboard a wall panel plays to choose its home, mode and theme ([#1617](https://github.com/yschimke/homeassistant-remotecompose/issues/1617)) ([9433744](https://github.com/yschimke/homeassistant-remotecompose/commit/943374407edf2cd8ea39d7d5d58a673b1a1ed46a))


### Bug Fixes

* library designs play as the app's own captures, rugged headings included ([#1612](https://github.com/yschimke/homeassistant-remotecompose/issues/1612)) ([c976571](https://github.com/yschimke/homeassistant-remotecompose/commit/c976571a93c4e67b210deed4f36bd1bb07eb93e9))
* the design library keeps under the server's file limit ([#1615](https://github.com/yschimke/homeassistant-remotecompose/issues/1615)) ([f979ace](https://github.com/yschimke/homeassistant-remotecompose/commit/f979aceec0a277593fc5a7382aadc1404c164bfa))

## [0.1.95](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.94...v0.1.95) (2026-11-14)


### Features

* a heading with an icon renders from its own card design ([#1608](https://github.com/yschimke/homeassistant-remotecompose/issues/1608)) ([dc64ec5](https://github.com/yschimke/homeassistant-remotecompose/commit/dc64ec535eaef76f7135e6f524bccdfc10b77e83))
* a wall panel client toolkit for ESP32 RemoteCompose players ([#1607](https://github.com/yschimke/homeassistant-remotecompose/issues/1607)) ([7603f11](https://github.com/yschimke/homeassistant-remotecompose/commit/7603f11675c9d18bdcc9ff908fce4e8a11306041))
* adopt mdi-icons for MDI glyphs, headings, and markdown ([#1593](https://github.com/yschimke/homeassistant-remotecompose/issues/1593)) ([8cc22cb](https://github.com/yschimke/homeassistant-remotecompose/commit/8cc22cbef67db803a064f9d9dbcb3c48d8c88f94))
* offer sign-in again to the restored instance, keeping its dashboards ([#1604](https://github.com/yschimke/homeassistant-remotecompose/issues/1604)) ([26aa5e1](https://github.com/yschimke/homeassistant-remotecompose/commit/26aa5e195199be5e01589314fe2a5417f1fc287b))
* the design server serves a face's glyphs as packs a small player caches ([#1606](https://github.com/yschimke/homeassistant-remotecompose/issues/1606)) ([d586dc3](https://github.com/yschimke/homeassistant-remotecompose/commit/d586dc30e8cbd6fb12eefd2144fc1c0601dd837d))
* the wall API packs a view into screens for a small panel ([#1605](https://github.com/yschimke/homeassistant-remotecompose/issues/1605)) ([0f7df16](https://github.com/yschimke/homeassistant-remotecompose/commit/0f7df1689d0ac602a7a9326405dcff8990306e1c))


### Bug Fixes

* **deps:** update compose-ai-tools to v2.92.0 ([#1598](https://github.com/yschimke/homeassistant-remotecompose/issues/1598)) ([dcd83b4](https://github.com/yschimke/homeassistant-remotecompose/commit/dcd83b4eb1445bbbdeb1e86182738af66a1822b4))
* **deps:** update dependency ch.qos.logback:logback-classic to v1.6.7 ([#1610](https://github.com/yschimke/homeassistant-remotecompose/issues/1610)) ([3c52a13](https://github.com/yschimke/homeassistant-remotecompose/commit/3c52a132cdb1f91896fc972195d2f4eab08c9394))
* **rc-converter:** use TRIM_MEMORY_UI_HIDDEN instead of deprecated TRIM_MEMORY_RUNNING_LOW ([#1596](https://github.com/yschimke/homeassistant-remotecompose/issues/1596)) ([d4b0a40](https://github.com/yschimke/homeassistant-remotecompose/commit/d4b0a4055f5051e4b1eb99a300e3ab477b614b13))
* sign out cleanly when a restore brings back undecryptable tokens ([#1597](https://github.com/yschimke/homeassistant-remotecompose/issues/1597)) ([a1b83ed](https://github.com/yschimke/homeassistant-remotecompose/commit/a1b83ed6587f739966e13c77a9dfa0286fb3fab8))


### Performance Improvements

* a design made for a known screen width lays its grids out for it ([#1601](https://github.com/yschimke/homeassistant-remotecompose/issues/1601)) ([69b4f02](https://github.com/yschimke/homeassistant-remotecompose/commit/69b4f02b470781a98b77a4745fc9a0a3cb6bdcc6))
* **terrazzo-core:** move TokenVault from preferencesDataStore to AtomicFile in noBackupFilesDir ([#1599](https://github.com/yschimke/homeassistant-remotecompose/issues/1599)) ([0620c47](https://github.com/yschimke/homeassistant-remotecompose/commit/0620c47afecf826191fe1ada7e2240dafe6c389f))

## [0.1.94](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.93...v0.1.94) (2026-11-13)


### Features

* author cards with rc-players' Compose Multiplatform creation API ([#1568](https://github.com/yschimke/homeassistant-remotecompose/issues/1568)) ([17e4f41](https://github.com/yschimke/homeassistant-remotecompose/commit/17e4f418ff2ef29ed97d45e5c0a3cbc6a3820043))


### Bug Fixes

* **a11y:** write card tap targets as named buttons ([#1573](https://github.com/yschimke/homeassistant-remotecompose/issues/1573)) ([980e412](https://github.com/yschimke/homeassistant-remotecompose/commit/980e412b51fd9baa43ead16e71ce8994b8fe32e9))
* **deps:** update compose-ai-tools ([#1574](https://github.com/yschimke/homeassistant-remotecompose/issues/1574)) ([46c3583](https://github.com/yschimke/homeassistant-remotecompose/commit/46c35837dd199158afd0ca8e236f0673eb0869b0))
* **deps:** update dependency ee.schimke.composeai:compose-preview-contracts-bom to v3.43.0 ([#1570](https://github.com/yschimke/homeassistant-remotecompose/issues/1570)) ([a7769b3](https://github.com/yschimke/homeassistant-remotecompose/commit/a7769b30059af29aaf9fc98354f1ddd51064f48c))
* **deps:** update dependency ee.schimke.composeai:compose-preview-daemon-bom to v3.27.6 ([#1564](https://github.com/yschimke/homeassistant-remotecompose/issues/1564)) ([ea19974](https://github.com/yschimke/homeassistant-remotecompose/commit/ea199749babcbe5a93f1df3bee5da0d1555ad63a))
* **deps:** update dependency ee.schimke.composeai:rc-players-bom to v3.1.2 ([#1566](https://github.com/yschimke/homeassistant-remotecompose/issues/1566)) ([2c28b04](https://github.com/yschimke/homeassistant-remotecompose/commit/2c28b04f999e3f251f74c96e3b0866807ef565f0))

## [0.1.93](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.92...v0.1.93) (2026-11-12)


### Features

* a small player's design is made for its profile, not level 6 ([#1547](https://github.com/yschimke/homeassistant-remotecompose/issues/1547)) ([1f1f6f4](https://github.com/yschimke/homeassistant-remotecompose/commit/1f1f6f4384bc356786af2a69f967180f5798bd46))
* design server makes wall designs for small players ([#1545](https://github.com/yschimke/homeassistant-remotecompose/issues/1545)) ([1550b07](https://github.com/yschimke/homeassistant-remotecompose/commit/1550b0718cae4c6941ec26dd09ced43c5cc62ebb))


### Bug Fixes

* **deps:** update compose-ai-tools ([#1562](https://github.com/yschimke/homeassistant-remotecompose/issues/1562)) ([7eb26a6](https://github.com/yschimke/homeassistant-remotecompose/commit/7eb26a62ed51bf94608a0989422e6753d7376aaf))
* **deps:** update dependency com.google.firebase:firebase-bom to v35.2.0 ([#1559](https://github.com/yschimke/homeassistant-remotecompose/issues/1559)) ([70dad27](https://github.com/yschimke/homeassistant-remotecompose/commit/70dad27c4f1dfdcb7109fd12c34297e2d189a8c0))
* **deps:** update dependency com.google.gms:google-services to v4.6.0 ([#1553](https://github.com/yschimke/homeassistant-remotecompose/issues/1553)) ([6d74599](https://github.com/yschimke/homeassistant-remotecompose/commit/6d745999e0f16abace5247cf5a3976becc810349))
* **deps:** update dependency ee.schimke.composeai:compose-preview-contracts-bom to v3.42.0 ([#1565](https://github.com/yschimke/homeassistant-remotecompose/issues/1565)) ([c83a7f9](https://github.com/yschimke/homeassistant-remotecompose/commit/c83a7f9fceeac4d0f1f9eb581aa3be4496f3c680))
* **deps:** update dependency firebase-admin to v14.5.1 ([#1561](https://github.com/yschimke/homeassistant-remotecompose/issues/1561)) ([6c2b3f6](https://github.com/yschimke/homeassistant-remotecompose/commit/6c2b3f6bfb6846e294dce098859acef5e32fe42b))
* **deps:** update kotlinx to v1.13.0 ([#1560](https://github.com/yschimke/homeassistant-remotecompose/issues/1560)) ([1085b61](https://github.com/yschimke/homeassistant-remotecompose/commit/1085b613ba56c67a5a1019630542535d40e15612))
* **deps:** update rc-players to 3.0.0, with the creation fork held at 2.29.0 ([#1555](https://github.com/yschimke/homeassistant-remotecompose/issues/1555)) ([d910b71](https://github.com/yschimke/homeassistant-remotecompose/commit/d910b719c041e20ea8c9839b46caec3a68c98a12))
* keep widgets following temporary moving states until settled ([#1552](https://github.com/yschimke/homeassistant-remotecompose/issues/1552)) ([8b9f42c](https://github.com/yschimke/homeassistant-remotecompose/commit/8b9f42c625f76ff294c14357044c657092bf3f97))

## [0.1.92](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.91...v0.1.92) (2026-11-09)


### Bug Fixes

* push the home's sun to wall display cards, not daytime stubs ([#1535](https://github.com/yschimke/homeassistant-remotecompose/issues/1535)) ([9aa2fd7](https://github.com/yschimke/homeassistant-remotecompose/commit/9aa2fd7cf074caadd00bbc9d02f79bb7d1aa49b7))
* register Compose graphics on the JVM before cards are captured ([#1538](https://github.com/yschimke/homeassistant-remotecompose/issues/1538)) ([b46bcfe](https://github.com/yschimke/homeassistant-remotecompose/commit/b46bcfeb54a96d45fd6efdb7c456ae448fd22282))
* **wear:** enable widget providers below API 37 ([#1540](https://github.com/yschimke/homeassistant-remotecompose/issues/1540)) ([fe5e479](https://github.com/yschimke/homeassistant-remotecompose/commit/fe5e479835b43f9dd808cf39134721c22edec0c3))

## [0.1.91](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.90...v0.1.91) (2026-11-08)


### Features

* add a desktop dashboard workspace and native commands ([#1533](https://github.com/yschimke/homeassistant-remotecompose/issues/1533)) ([45c9ef6](https://github.com/yschimke/homeassistant-remotecompose/commit/45c9ef66624cb87c7725e2fab33590b2399907ef))


### Bug Fixes

* **deps:** update dependency ee.schimke.composeai:data-render-core to v3.40.0 ([#1513](https://github.com/yschimke/homeassistant-remotecompose/issues/1513)) ([a3bbc6d](https://github.com/yschimke/homeassistant-remotecompose/commit/a3bbc6dabb938e8831280cd5618340dc8545df65))

## [0.1.90](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.89...v0.1.90) (2026-11-08)


### Bug Fixes

* **deps:** update compose-ai-tools ([#1526](https://github.com/yschimke/homeassistant-remotecompose/issues/1526)) ([ea39de6](https://github.com/yschimke/homeassistant-remotecompose/commit/ea39de6de888ea8bb618efe0fa076d7b511da4b0))
* open card designs library from Home Assistant sidebar ([#1529](https://github.com/yschimke/homeassistant-remotecompose/issues/1529)) ([c6b5541](https://github.com/yschimke/homeassistant-remotecompose/commit/c6b5541ca08c98e76d9f7c2ae611261458a04b25))
* wall polls on one card all get its change ([#1524](https://github.com/yschimke/homeassistant-remotecompose/issues/1524)) ([06b4fe8](https://github.com/yschimke/homeassistant-remotecompose/commit/06b4fe800b2d8af0d503dfa2963ff2dca2422454))

## [0.1.89](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.88...v0.1.89) (2026-11-07)


### Features

* **desktop:** app icons and an AUR terrazzo-bin package ([#1518](https://github.com/yschimke/homeassistant-remotecompose/issues/1518)) ([48120de](https://github.com/yschimke/homeassistant-remotecompose/commit/48120de879ded71e9c6a67b942054930c68f05c5))
* one design list for the theme, and Developer and Designers settings sections ([#1509](https://github.com/yschimke/homeassistant-remotecompose/issues/1509)) ([3fe5d9b](https://github.com/yschimke/homeassistant-remotecompose/commit/3fe5d9b9199bcb459917e87024cd6d99359ed2f4))
* wall display API for non-browser displays ([#1520](https://github.com/yschimke/homeassistant-remotecompose/issues/1520)) ([6fd89b9](https://github.com/yschimke/homeassistant-remotecompose/commit/6fd89b94cc999fd465895d0bb2ac2cb3dbdd7a57))


### Bug Fixes

* **deps:** update compose-ai-tools ([#1512](https://github.com/yschimke/homeassistant-remotecompose/issues/1512)) ([c2b32df](https://github.com/yschimke/homeassistant-remotecompose/commit/c2b32df5eb79f80a86fe333627fe9d50f0f10908))
* don't crash when the socket drops during the design-server check ([#1519](https://github.com/yschimke/homeassistant-remotecompose/issues/1519)) ([03a052d](https://github.com/yschimke/homeassistant-remotecompose/commit/03a052d2160e39a4025ce7ce77f7ad519baa8db3))
* **notify:** wrap the live card so Android 17 shows it ([#1515](https://github.com/yschimke/homeassistant-remotecompose/issues/1515)) ([6ad8c46](https://github.com/yschimke/homeassistant-remotecompose/commit/6ad8c46204b7b0128c8e56094cdfe6c84a3083dc))
* **quest:** skip the QuestActivity activity preview ([#1514](https://github.com/yschimke/homeassistant-remotecompose/issues/1514)) ([949ff0e](https://github.com/yschimke/homeassistant-remotecompose/commit/949ff0e4a64444ccf5efc367af50958a213335c2))

## [0.1.88](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.87...v0.1.88) (2026-11-07)


### Features

* draw widgets' card fonts on the phone or by the design server ([#1508](https://github.com/yschimke/homeassistant-remotecompose/issues/1508)) ([fba8d85](https://github.com/yschimke/homeassistant-remotecompose/commit/fba8d856f3643e7546ba6082aab47a04609e49cd))
* show camera feeds in Rugged Digital's LCD window ([#1506](https://github.com/yschimke/homeassistant-remotecompose/issues/1506)) ([77b2392](https://github.com/yschimke/homeassistant-remotecompose/commit/77b2392a92bb33a417afe3bb840a8c6934dd4715))

## [0.1.87](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.86...v0.1.87) (2026-11-07)


### Features

* bitmap-font filter for widget hosts, applied by the design server for Wear designs ([#1493](https://github.com/yschimke/homeassistant-remotecompose/issues/1493)) ([29f0fb7](https://github.com/yschimke/homeassistant-remotecompose/commit/29f0fb7e982447798d80a2361392b4e0d3323d57))
* draw Rugged Digital's heading font on launcher widgets ([#1503](https://github.com/yschimke/homeassistant-remotecompose/issues/1503)) ([77f6095](https://github.com/yschimke/homeassistant-remotecompose/commit/77f6095b2935d052403325ae04c63d35882cb47f))


### Bug Fixes

* **deps:** update androidx-compose ([#1457](https://github.com/yschimke/homeassistant-remotecompose/issues/1457)) ([3bf71f6](https://github.com/yschimke/homeassistant-remotecompose/commit/3bf71f6eddabbfc58d7898b2e5202713cd13ea80))
* **deps:** update dependency ee.schimke.composeai:rc-players-bom to v2.25.0 ([#1495](https://github.com/yschimke/homeassistant-remotecompose/issues/1495)) ([118194d](https://github.com/yschimke/homeassistant-remotecompose/commit/118194d4a34a4ef0570b0a71f3157710cd8e8ac0))

## [0.1.86](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.85...v0.1.86) (2026-11-06)


### ⚠ BREAKING CHANGES

* **ha:** Home Assistant 2026.11 or newer is required, and releases are no longer published to homeassistant-remotecompose-out. Users on that repository remove it and add this one in the Marketplace.

### Features

* **ha:** publish the integration for the Home Assistant Marketplace ([#1490](https://github.com/yschimke/homeassistant-remotecompose/issues/1490)) ([d3ad113](https://github.com/yschimke/homeassistant-remotecompose/commit/d3ad113b3939a2ed7e96b0287ba0dbeee13d962c))
* **rugged:** LCD screens are the watch's display windows ([#1478](https://github.com/yschimke/homeassistant-remotecompose/issues/1478)) ([f7f4f42](https://github.com/yschimke/homeassistant-remotecompose/commit/f7f4f4279690f9f57d162e46e13f328948e271ed))
* **rugged:** section headings in the G-SPOT lettering's face ([#1482](https://github.com/yschimke/homeassistant-remotecompose/issues/1482)) ([4d56e16](https://github.com/yschimke/homeassistant-remotecompose/commit/4d56e16f78fdb91f8f0f3b73dc8f652a648b3ab2))
* serve card fonts by URL from the design server ([#1489](https://github.com/yschimke/homeassistant-remotecompose/issues/1489)) ([ac7e61b](https://github.com/yschimke/homeassistant-remotecompose/commit/ac7e61b34faa11c59b4fdf4c63882b2a1899c7bf))


### Bug Fixes

* **deps:** rc-players 2.24.0 and Remote Compose 1.0.0-alpha23 ([#1487](https://github.com/yschimke/homeassistant-remotecompose/issues/1487)) ([fdbff7e](https://github.com/yschimke/homeassistant-remotecompose/commit/fdbff7e6b6f742fa3fae2651b4ef4482e2cf518d))
* **deps:** update compose-ai-tools ([#1488](https://github.com/yschimke/homeassistant-remotecompose/issues/1488)) ([a28ee40](https://github.com/yschimke/homeassistant-remotecompose/commit/a28ee400ac8f8810a751e5d294e4d564398f845d))
* **deps:** update ktfmt.gradle to v0.28.0 ([#1486](https://github.com/yschimke/homeassistant-remotecompose/issues/1486)) ([fbfea4c](https://github.com/yschimke/homeassistant-remotecompose/commit/fbfea4ce65b627ce651eae2c7e94eb4959f83e42))
* **rugged:** bound the display window's scale by its box's width ([#1481](https://github.com/yschimke/homeassistant-remotecompose/issues/1481)) ([f2b5698](https://github.com/yschimke/homeassistant-remotecompose/commit/f2b56989b4233f70e45ea4218e5d05e0f0a8bcc2))

## [0.1.85](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.84...v0.1.85) (2026-11-05)


### Features

* offer Play updates to testers at once, everyone else after a week ([#1477](https://github.com/yschimke/homeassistant-remotecompose/issues/1477)) ([7c9bcc4](https://github.com/yschimke/homeassistant-remotecompose/commit/7c9bcc47016d07a905c1c6af075bf0dc956963a1))
* rugged complication cells are the watch's display windows, backlit when on ([#1472](https://github.com/yschimke/homeassistant-remotecompose/issues/1472)) ([1693e97](https://github.com/yschimke/homeassistant-remotecompose/commit/1693e97b3a7116f8c69f73f58ec84737c8b33322))
* **rugged:** draw complication windows after the GShark face's chamber recipe ([#1475](https://github.com/yschimke/homeassistant-remotecompose/issues/1475)) ([c7d502e](https://github.com/yschimke/homeassistant-remotecompose/commit/c7d502e112cc90b9d7d4d392c22a3d239dad01b7))
* trim the dashboard overflow menu ([#1474](https://github.com/yschimke/homeassistant-remotecompose/issues/1474)) ([9cb1208](https://github.com/yschimke/homeassistant-remotecompose/commit/9cb1208ddc44c717da41189094dbc0012df48165))


### Bug Fixes

* **deps:** update compose-ai-tools ([#1471](https://github.com/yschimke/homeassistant-remotecompose/issues/1471)) ([8c20e71](https://github.com/yschimke/homeassistant-remotecompose/commit/8c20e711e8681d9d839944eb9e0eb187cb356eda))
* **rugged:** complication window chrome follows host theme roles ([#1476](https://github.com/yschimke/homeassistant-remotecompose/issues/1476)) ([c20fafe](https://github.com/yschimke/homeassistant-remotecompose/commit/c20fafe90ce773bbd0de6f274c4b3d5cd0de0c92))

## [0.1.84](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.83...v0.1.84) (2026-11-05)


### Features

* rugged digital theme kit — a sports-watch display with ghosted segments ([#1463](https://github.com/yschimke/homeassistant-remotecompose/issues/1463)) ([339e060](https://github.com/yschimke/homeassistant-remotecompose/commit/339e0609a3646c4a38b671251843746131e5fc06))


### Bug Fixes

* rugged clock reads as one time label; complication tiles are 48dp targets ([#1469](https://github.com/yschimke/homeassistant-remotecompose/issues/1469)) ([f765161](https://github.com/yschimke/homeassistant-remotecompose/commit/f765161782174dcf2150862a44dc6e568c408dce))

## [0.1.83](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.82...v0.1.83) (2026-11-04)


### Features

* **app:** offer Unlock where a locked tap fails ([#1448](https://github.com/yschimke/homeassistant-remotecompose/issues/1448)) ([4421595](https://github.com/yschimke/homeassistant-remotecompose/commit/442159561f84dea7277a658037e036b0b98a61c2))
* complete theme kits — Wear container, charts, text surfaces and layouts as slots ([#1442](https://github.com/yschimke/homeassistant-remotecompose/issues/1442)) ([fd3721d](https://github.com/yschimke/homeassistant-remotecompose/commit/fd3721de49985d345486d34899705ea05ed02451))
* move the control dial, media transport keys and button icon chip into slots ([#1440](https://github.com/yschimke/homeassistant-remotecompose/issues/1440)) ([3d21c2a](https://github.com/yschimke/homeassistant-remotecompose/commit/3d21c2a492cebf15fedce943db9bbd7838dd5e48))
* resume cloud agent requests from any client and review drafts on the dashboard ([#1443](https://github.com/yschimke/homeassistant-remotecompose/issues/1443)) ([b20d428](https://github.com/yschimke/homeassistant-remotecompose/commit/b20d4284528fd2ce57b47f0f118cdbea23a192d5))
* scoped agent sessions for a dashboard, a section or a card, with no request box ([#1450](https://github.com/yschimke/homeassistant-remotecompose/issues/1450)) ([4dfb053](https://github.com/yschimke/homeassistant-remotecompose/commit/4dfb053f82d618a16b2feeeb828f29fede21ebba))
* theme kits — component grammar and slots so cards and themes stop multiplying ([#1430](https://github.com/yschimke/homeassistant-remotecompose/issues/1430)) ([e9d00bb](https://github.com/yschimke/homeassistant-remotecompose/commit/e9d00bb5ab0d71bee8fefae7224bcc0e9f26f9e8))


### Bug Fixes

* 48dp cover buttons and no tappable slivers in Wear stacks ([#1452](https://github.com/yschimke/homeassistant-remotecompose/issues/1452)) ([616ae45](https://github.com/yschimke/homeassistant-remotecompose/commit/616ae4516e4e1661013b1ec0d8f6524d2df4fc8d))
* capture matrix launcher cells at their size, so they don't show the error triangle ([#1454](https://github.com/yschimke/homeassistant-remotecompose/issues/1454)) ([4bfd645](https://github.com/yschimke/homeassistant-remotecompose/commit/4bfd6450d90692456da632a1e01dc239e03c072b))
* check the agent session's keyboard test against the settled keyboard ([#1461](https://github.com/yschimke/homeassistant-remotecompose/issues/1461)) ([68972bf](https://github.com/yschimke/homeassistant-remotecompose/commit/68972bfd1c00f3eb4c3bdaea21e0cd921c99d78d))
* **deps:** update androidx ([#1456](https://github.com/yschimke/homeassistant-remotecompose/issues/1456)) ([a3e1e1d](https://github.com/yschimke/homeassistant-remotecompose/commit/a3e1e1d0c132f4e89433aa23a2d2c2e056359f85))
* **deps:** update meta.spatial to v0.15.0 ([#1433](https://github.com/yschimke/homeassistant-remotecompose/issues/1433)) ([a45a56b](https://github.com/yschimke/homeassistant-remotecompose/commit/a45a56bd949369d0928cff31765a8a7d7eef4151))

## [0.1.82](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.81...v0.1.82) (2026-11-03)


### Features

* connect an agent once, then edit cards and dashboards with it live ([#1425](https://github.com/yschimke/homeassistant-remotecompose/issues/1425)) ([9bdd307](https://github.com/yschimke/homeassistant-remotecompose/commit/9bdd307d6c1b3d2711a8f42a8055b13c8f416b5c))
* one flow for everyone: Ask your agent ([#1429](https://github.com/yschimke/homeassistant-remotecompose/issues/1429)) ([ae4f384](https://github.com/yschimke/homeassistant-remotecompose/commit/ae4f3846d2a8b12d1faa815235e09f0a58cc54d2))

## [0.1.81](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.80...v0.1.81) (2026-11-03)


### Features

* live agent sessions with join codes, presence and conversation ([#1422](https://github.com/yschimke/homeassistant-remotecompose/issues/1422)) ([a1df410](https://github.com/yschimke/homeassistant-remotecompose/commit/a1df41024da448d587218bef3858eee03ab3c2d1))


### Bug Fixes

* include EGL for card design image publishing ([#1421](https://github.com/yschimke/homeassistant-remotecompose/issues/1421)) ([3f6bd1a](https://github.com/yschimke/homeassistant-remotecompose/commit/3f6bd1a561106292ae682c1e4a22ebea94f730ea))

## [0.1.80](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.79...v0.1.80) (2026-11-02)


### Bug Fixes

* preserve card edits and share private selections ([#1419](https://github.com/yschimke/homeassistant-remotecompose/issues/1419)) ([3a19dee](https://github.com/yschimke/homeassistant-remotecompose/commit/3a19deed6f1c03d943f138df98e6bb30ef4746ed))

## [0.1.79](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.78...v0.1.79) (2026-11-02)


### Features

* add scoped cloud card design sessions ([#1399](https://github.com/yschimke/homeassistant-remotecompose/issues/1399)) ([9ddd809](https://github.com/yschimke/homeassistant-remotecompose/commit/9ddd80915afff72862e311575acfb5aa88ca5a34))
* integrate garage card editing and Wear rendering ([#1410](https://github.com/yschimke/homeassistant-remotecompose/issues/1410)) ([4144a42](https://github.com/yschimke/homeassistant-remotecompose/commit/4144a427c942620a20582d63c69231529200d424))
* let agents discover dashboard edit requests ([#1397](https://github.com/yschimke/homeassistant-remotecompose/issues/1397)) ([f85d8e3](https://github.com/yschimke/homeassistant-remotecompose/commit/f85d8e382ac16596934c69f6cf275911f1b456f6))


### Bug Fixes

* **deps:** update compose-ai-tools ([#1385](https://github.com/yschimke/homeassistant-remotecompose/issues/1385)) ([52b3fb6](https://github.com/yschimke/homeassistant-remotecompose/commit/52b3fb61e79bb9edc1289e5595ce774aeea7bd78))
* **deps:** update compose-ai-tools ([#1391](https://github.com/yschimke/homeassistant-remotecompose/issues/1391)) ([0c23087](https://github.com/yschimke/homeassistant-remotecompose/commit/0c2308772e398f4ae3b4510ddfecaad179b54d6f))
* **deps:** update compose-ai-tools ([#1396](https://github.com/yschimke/homeassistant-remotecompose/issues/1396)) ([c9f0f8b](https://github.com/yschimke/homeassistant-remotecompose/commit/c9f0f8b4b2b76270a839fe0c6928352528a07e92))
* **deps:** update compose-ai-tools ([#1413](https://github.com/yschimke/homeassistant-remotecompose/issues/1413)) ([99076c6](https://github.com/yschimke/homeassistant-remotecompose/commit/99076c6e3f376d8f2ac7c1d6d19eafe4863ea42a))
* **deps:** update dependency ee.schimke.composeai:data-render-core to v3.39.1 ([#1390](https://github.com/yschimke/homeassistant-remotecompose/issues/1390)) ([8abcd42](https://github.com/yschimke/homeassistant-remotecompose/commit/8abcd4202158a477fd57af6fb8952ce958e2030f))

## [0.1.78](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.77...v0.1.78) (2026-10-31)


### Features

* add Quest sign-in support ([#1378](https://github.com/yschimke/homeassistant-remotecompose/issues/1378)) ([a2feee3](https://github.com/yschimke/homeassistant-remotecompose/commit/a2feee3d82d588cd93f6a339f2965a9994851757))
* **quest:** improve spatial room controls ([#1381](https://github.com/yschimke/homeassistant-remotecompose/issues/1381)) ([7d35520](https://github.com/yschimke/homeassistant-remotecompose/commit/7d35520adf67c4d1ecec80430e41a2bbe31d9cce))
* release the card design add-on with each Terrazzo release ([#1382](https://github.com/yschimke/homeassistant-remotecompose/issues/1382)) ([86702b8](https://github.com/yschimke/homeassistant-remotecompose/commit/86702b85ad29ec3d4b9ff95a37773c2b30fe9309))
* **wear:** improve upgrades and navigation ([#1377](https://github.com/yschimke/homeassistant-remotecompose/issues/1377)) ([81ce140](https://github.com/yschimke/homeassistant-remotecompose/commit/81ce14070144db34f29d54ef2c513790923392e5))


### Bug Fixes

* **deps:** update ktor to v3.6.1 ([#1342](https://github.com/yschimke/homeassistant-remotecompose/issues/1342)) ([f34e232](https://github.com/yschimke/homeassistant-remotecompose/commit/f34e232b58e44279169b707cde13c44200357f80))
* **deps:** update mockserver to v9.2.0 ([#1355](https://github.com/yschimke/homeassistant-remotecompose/issues/1355)) ([d299411](https://github.com/yschimke/homeassistant-remotecompose/commit/d299411bad1079ac20b51989cec261deed8263bd))

## [0.1.77](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.76...v0.1.77) (2026-10-31)


### Features

* **wear:** a simpler watch that only views, and findable watch widgets ([#1367](https://github.com/yschimke/homeassistant-remotecompose/issues/1367)) ([ac4972d](https://github.com/yschimke/homeassistant-remotecompose/commit/ac4972de033c52ad6816e7620427545512eca7a2))
* **wear:** list the watch widgets as Terrazzo ([#1368](https://github.com/yschimke/homeassistant-remotecompose/issues/1368)) ([409d28e](https://github.com/yschimke/homeassistant-remotecompose/commit/409d28e58ba3a6d7421f08095bf40af1d4f75139))


### Bug Fixes

* **app:** declare ARCore optional so Play accepts the release bundle ([#1371](https://github.com/yschimke/homeassistant-remotecompose/issues/1371)) ([bbecfbb](https://github.com/yschimke/homeassistant-remotecompose/commit/bbecfbb7a83ce761f4ccc69b7178ec5c86dc1aab))
* **deps:** update compose-ai-tools ([#1362](https://github.com/yschimke/homeassistant-remotecompose/issues/1362)) ([e51588a](https://github.com/yschimke/homeassistant-remotecompose/commit/e51588a4637f297532d67b2a07b7ecd38d5fc3ed))
* **wear:** stop dropping every live stream frame on the watch ([#1365](https://github.com/yschimke/homeassistant-remotecompose/issues/1365)) ([f3c1aa0](https://github.com/yschimke/homeassistant-remotecompose/commit/f3c1aa0a80a2bdc13a4876254c8b9ab4bf34592f))
* **widgets:** keep the 1.1 header on API 37 launcher documents ([#1372](https://github.com/yschimke/homeassistant-remotecompose/issues/1372)) ([8e54a74](https://github.com/yschimke/homeassistant-remotecompose/commit/8e54a74fe95e634081f41b5e820804c9a98a7d52))

## [0.1.76](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.75...v0.1.76) (2026-10-31)


### Bug Fixes

* **app:** let R8 build the release with the Android XR libraries ([#1360](https://github.com/yschimke/homeassistant-remotecompose/issues/1360)) ([cc1e5e9](https://github.com/yschimke/homeassistant-remotecompose/commit/cc1e5e9efa4a42388c4aa26778cc7be0ccde3938))

## [0.1.75](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.74...v0.1.75) (2026-10-30)


### Features

* a private design server as a Home Assistant add-on ([#1356](https://github.com/yschimke/homeassistant-remotecompose/issues/1356)) ([aabf860](https://github.com/yschimke/homeassistant-remotecompose/commit/aabf8602c625a4554cd60c099b3e3d5c3da4646c))
* **design-server:** record whether a Wear widget design reads host.ambient ([#1349](https://github.com/yschimke/homeassistant-remotecompose/issues/1349)) ([90a46b8](https://github.com/yschimke/homeassistant-remotecompose/commit/90a46b8429e0ef8837bf03e222ef8de5e24598ec))
* **home-assistant:** let an admin allow a Terrazzo web install's origin from a repair ([#1345](https://github.com/yschimke/homeassistant-remotecompose/issues/1345)) ([9174212](https://github.com/yschimke/homeassistant-remotecompose/commit/91742124de48776e6f6fc46eecac0e5bc841661f))


### Bug Fixes

* **cards:** date a week-old logbook change with the offset in force then ([#1353](https://github.com/yschimke/homeassistant-remotecompose/issues/1353)) ([f353ac6](https://github.com/yschimke/homeassistant-remotecompose/commit/f353ac68d1f2ff47e113a9ce16135e504c0d9589))
* **deps:** update compose-ai-tools ([#1350](https://github.com/yschimke/homeassistant-remotecompose/issues/1350)) ([1f38e96](https://github.com/yschimke/homeassistant-remotecompose/commit/1f38e9667f137854a6e3f8544ced491b5b4f8c17))
* **deps:** update mockserver to v9 ([#1351](https://github.com/yschimke/homeassistant-remotecompose/issues/1351)) ([85d4098](https://github.com/yschimke/homeassistant-remotecompose/commit/85d4098c5a3809fe47260c8c407dcdd62d4e631a))

## [0.1.74](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.73...v0.1.74) (2026-10-29)


### Features

* **cards:** every card goes dark while ambient ([#1339](https://github.com/yschimke/homeassistant-remotecompose/issues/1339)) ([101a5fd](https://github.com/yschimke/homeassistant-remotecompose/commit/101a5fd38c07c4ae9223ad22ee417933f1ff85a8))
* **cards:** logbook shows when from HA's last_changed, worked out in the document ([#1326](https://github.com/yschimke/homeassistant-remotecompose/issues/1326)) ([698269d](https://github.com/yschimke/homeassistant-remotecompose/commit/698269d322ccfe4dcb3e7723088a82537bc1c779))
* **design-server:** play designs live with an ambient switch and changing values ([#1334](https://github.com/yschimke/homeassistant-remotecompose/issues/1334)) ([085bbfe](https://github.com/yschimke/homeassistant-remotecompose/commit/085bbfe587ea90eb799921bb69d56546da7ee97f))
* M3 Expressive slider, and a pull request's design changes in the design browser ([#1330](https://github.com/yschimke/homeassistant-remotecompose/issues/1330)) ([83c69fe](https://github.com/yschimke/homeassistant-remotecompose/commit/83c69feb106682ee291eb641f97bdd103bc42444))
* **motion:** M3 Expressive press, shape morph, wavy progress and loader ([#1325](https://github.com/yschimke/homeassistant-remotecompose/issues/1325)) ([b8212d6](https://github.com/yschimke/homeassistant-remotecompose/commit/b8212d60a3de4855284579de27a8c76e3dece27c))
* **motion:** runtime ambient flag for low-power displays ([#1333](https://github.com/yschimke/homeassistant-remotecompose/issues/1333)) ([e27e49c](https://github.com/yschimke/homeassistant-remotecompose/commit/e27e49c565394cb9f85da3169925a643cd000740))
* room controls on Android XR glasses with Glimmer, on Compose 1.13 ([#1340](https://github.com/yschimke/homeassistant-remotecompose/issues/1340)) ([44e1fe6](https://github.com/yschimke/homeassistant-remotecompose/commit/44e1fe677b873165afb4d93fc324f83325a03e06))
* room controls on Meta Quest with scene previews ([#1331](https://github.com/yschimke/homeassistant-remotecompose/issues/1331)) ([39bb475](https://github.com/yschimke/homeassistant-remotecompose/commit/39bb475dda394b15cd3e2af842649bb08219405f))
* snap pinned room controls to walls on an XR headset ([#1324](https://github.com/yschimke/homeassistant-remotecompose/issues/1324)) ([2728159](https://github.com/yschimke/homeassistant-remotecompose/commit/2728159e1924f4b36ddb9cc02ffcc03511995dae))
* **wear:** ambient mode for the app's cards ([#1343](https://github.com/yschimke/homeassistant-remotecompose/issues/1343)) ([d43efa3](https://github.com/yschimke/homeassistant-remotecompose/commit/d43efa3b54d44e8083586706b6e37aaf4f1c954c))


### Bug Fixes

* **previews:** load demo camera images synchronously in screen previews ([#1335](https://github.com/yschimke/homeassistant-remotecompose/issues/1335)) ([eb7595c](https://github.com/yschimke/homeassistant-remotecompose/commit/eb7595c57446300bc8efb6e723b6d4ed58b0e5ee))

## [0.1.73](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.72...v0.1.73) (2026-10-29)


### Features

* motion archetypes for every card style, reduced motion ([#1321](https://github.com/yschimke/homeassistant-remotecompose/issues/1321)) ([6463292](https://github.com/yschimke/homeassistant-remotecompose/commit/64632925c729e63842aa93f722cc797a0c2157c3))
* motion layer with M3 Expressive and ambient schemes, M3 switch ([#1317](https://github.com/yschimke/homeassistant-remotecompose/issues/1317)) ([71f53e8](https://github.com/yschimke/homeassistant-remotecompose/commit/71f53e816dea28c3422048f745445b83f3bf100d))
* room controls with an Android XR spatial layout ([#1319](https://github.com/yschimke/homeassistant-remotecompose/issues/1319)) ([3762d2a](https://github.com/yschimke/homeassistant-remotecompose/commit/3762d2a377e9ab57a540c4b14b26556e61ab9366))
* **studio:** card studio wizard, signed in by the app, with clear handoff errors ([#1316](https://github.com/yschimke/homeassistant-remotecompose/issues/1316)) ([a1f1a09](https://github.com/yschimke/homeassistant-remotecompose/commit/a1f1a09b8759ed173cc0057b23871d7c5db899f5))


### Bug Fixes

* **deps:** update dependency androidx.xr.arcore:arcore to v1.0.0 ([#1320](https://github.com/yschimke/homeassistant-remotecompose/issues/1320)) ([1c302fe](https://github.com/yschimke/homeassistant-remotecompose/commit/1c302feac7f84fce2b73d7b737d8d2493ec54508))


### Performance Improvements

* **compose:** node-based card modifiers, content types, draw-phase flash ([#1318](https://github.com/yschimke/homeassistant-remotecompose/issues/1318)) ([4ef5982](https://github.com/yschimke/homeassistant-remotecompose/commit/4ef598252aaeecc3b0e8ddcee0281c4439e1f494))
* **wear:** hold live values in a stable WearValues, one state per entity ([#1313](https://github.com/yschimke/homeassistant-remotecompose/issues/1313)) ([244d3c1](https://github.com/yschimke/homeassistant-remotecompose/commit/244d3c19191ad7bcf96e0950351d518b05c01d16))

## [0.1.72](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.71...v0.1.72) (2026-10-28)


### Features

* **cards:** shutter cards follow the cover through named slots ([#1307](https://github.com/yschimke/homeassistant-remotecompose/issues/1307)) ([803b06e](https://github.com/yschimke/homeassistant-remotecompose/commit/803b06e1b83017e46c9b6e7a12d08a589eabd150))
* **cards:** slider controls with an in-document slide-to-unlock lock ([#1305](https://github.com/yschimke/homeassistant-remotecompose/issues/1305)) ([3fc9f92](https://github.com/yschimke/homeassistant-remotecompose/commit/3fc9f92e6b0d584581b4493ee625465b6bc92d15))


### Bug Fixes

* **design-server:** list only ha-cards designs from UI Builder in /api/my/studio ([#1300](https://github.com/yschimke/homeassistant-remotecompose/issues/1300)) ([86b36f0](https://github.com/yschimke/homeassistant-remotecompose/commit/86b36f04c8d0ed93ed0ed9c41495895f6d68dd5b))
* **notify:** drop BigTextStyle when a live card is attached ([#1303](https://github.com/yschimke/homeassistant-remotecompose/issues/1303)) ([a59045c](https://github.com/yschimke/homeassistant-remotecompose/commit/a59045c9c2afd8278c6ba3bcdb46306178860e43))
* **wasmo:** say when settings fall back to the browser and let sign-out forget ([#1306](https://github.com/yschimke/homeassistant-remotecompose/issues/1306)) ([0830d37](https://github.com/yschimke/homeassistant-remotecompose/commit/0830d37ed35ef446e986f278db2cee6926a5e8b1))
* **wear:** stop the scroll hint replaying on every live value ([#1310](https://github.com/yschimke/homeassistant-remotecompose/issues/1310)) ([b2b8eaa](https://github.com/yschimke/homeassistant-remotecompose/commit/b2b8eaa5c07c3ecb02f9d0e58d825f5d3c454266))


### Performance Improvements

* **wear:** recompose a card only when its own values change ([#1311](https://github.com/yschimke/homeassistant-remotecompose/issues/1311)) ([413a021](https://github.com/yschimke/homeassistant-remotecompose/commit/413a0217b8515aa3bb4be3f7beb85ae65bd4ea34))

## [0.1.71](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.70...v0.1.71) (2026-10-27)


### Features

* **app:** sign in to the card design server with GitHub, not a pasted token ([#1297](https://github.com/yschimke/homeassistant-remotecompose/issues/1297)) ([9f175f3](https://github.com/yschimke/homeassistant-remotecompose/commit/9f175f3e03c3cbc6eb61309f872d95e7529f42cc))
* **design-server:** list designs people made in UI Builder in /api/my/studio ([#1294](https://github.com/yschimke/homeassistant-remotecompose/issues/1294)) ([14a2fbb](https://github.com/yschimke/homeassistant-remotecompose/commit/14a2fbbfda81dda08d32fe75450e64c6ab7c34e0))
* **design-server:** publish designs without a deployment, with a preview channel per PR ([#1292](https://github.com/yschimke/homeassistant-remotecompose/issues/1292)) ([faf605d](https://github.com/yschimke/homeassistant-remotecompose/commit/faf605decf6fbf691e81fc3ae9bce63beff49dda))
* **design-server:** reuse the preview server's sign-in on a shared host ([#1288](https://github.com/yschimke/homeassistant-remotecompose/issues/1288)) ([07a17ba](https://github.com/yschimke/homeassistant-remotecompose/commit/07a17ba854b5e48be497c7d22b8646b12ddd607f))
* **widget:** open the app on the widget's card, scrolled into view ([#1298](https://github.com/yschimke/homeassistant-remotecompose/issues/1298)) ([a5ae3f2](https://github.com/yschimke/homeassistant-remotecompose/commit/a5ae3f2d1166e6c6a76a577b3eba9e8f59c12515))


### Bug Fixes

* **deps:** update dependency ee.schimke.composeai:rc-players-bom to v2.20.1 ([#1293](https://github.com/yschimke/homeassistant-remotecompose/issues/1293)) ([14a1345](https://github.com/yschimke/homeassistant-remotecompose/commit/14a1345a30f3b5714d4f7e092fc609852912f4d4))
* **design-server:** refuse cross-origin POSTs to /my and /api/my, and publish after scheduled merges ([#1290](https://github.com/yschimke/homeassistant-remotecompose/issues/1290)) ([57bcdf6](https://github.com/yschimke/homeassistant-remotecompose/commit/57bcdf6d310ac14c12bf7282185b0757dc57bb1b))
* **play:** replace preview screenshots with real app captures ([#1295](https://github.com/yschimke/homeassistant-remotecompose/issues/1295)) ([25a3cf0](https://github.com/yschimke/homeassistant-remotecompose/commit/25a3cf07151a673caa33ad0876d52b717d78f6f0))
* **widgets:** fit every card to its launcher widget ([#1291](https://github.com/yschimke/homeassistant-remotecompose/issues/1291)) ([22a7003](https://github.com/yschimke/homeassistant-remotecompose/commit/22a70036562fbb2272830ecb9741ec0e9d9e15c4))

## [0.1.70](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.69...v0.1.70) (2026-10-27)


### Features

* **widgets:** per-widget live updates, with in-app and routine refresh for all ([#1285](https://github.com/yschimke/homeassistant-remotecompose/issues/1285)) ([7ff4992](https://github.com/yschimke/homeassistant-remotecompose/commit/7ff4992d2bc6a15c38aa56a8b09dada201a7cedc))
* **widgets:** wake the app when a widget's entity visibly changes ([#1283](https://github.com/yschimke/homeassistant-remotecompose/issues/1283)) ([c936344](https://github.com/yschimke/homeassistant-remotecompose/commit/c93634418dd56a01032f5e97f6c8ee9f996f79a3))


### Bug Fixes

* **design-server:** sign in under /my/auth so ha.coo.ee can route it ([#1286](https://github.com/yschimke/homeassistant-remotecompose/issues/1286)) ([7bde79b](https://github.com/yschimke/homeassistant-remotecompose/commit/7bde79bc9c866e80fbfb52be10a7a74f29242868))
* **push-relay:** report FCM's refusal code; say notifications arrive while closed ([#1287](https://github.com/yschimke/homeassistant-remotecompose/issues/1287)) ([8519247](https://github.com/yschimke/homeassistant-remotecompose/commit/85192474ebd151abe2bbe282926a356d5d338b29))

## [0.1.69](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.68...v0.1.69) (2026-10-26)


### Features

* **cards:** draw a picture-entity card's camera_image ([#1276](https://github.com/yschimke/homeassistant-remotecompose/issues/1276)) ([9445863](https://github.com/yschimke/homeassistant-remotecompose/commit/9445863d485ca00201e44246cf2fd162aee477b7))
* **cards:** draw a picture-glance card's picture ([#1281](https://github.com/yschimke/homeassistant-remotecompose/issues/1281)) ([5d530bd](https://github.com/yschimke/homeassistant-remotecompose/commit/5d530bd2dc7c5351668705d1c7e4560bb70abb07))
* choose Wear widget cards on the phone ([#1273](https://github.com/yschimke/homeassistant-remotecompose/issues/1273)) ([411a1a9](https://github.com/yschimke/homeassistant-remotecompose/commit/411a1a9550d4c74d4615576b57ed4e4f08571af3))
* **designs:** publish a private card design from the app, end to end ([#1274](https://github.com/yschimke/homeassistant-remotecompose/issues/1274)) ([ac1f369](https://github.com/yschimke/homeassistant-remotecompose/commit/ac1f369cf3b23c31355d894741481bc660cc0a5e))
* **more-info:** colour swatches, unlock confirmation, paired cameras ([#1271](https://github.com/yschimke/homeassistant-remotecompose/issues/1271)) ([c60bbb2](https://github.com/yschimke/homeassistant-remotecompose/commit/c60bbb2cc3fe95a6022a9ae23b0a3b59e4c25155))
* **more-info:** control devices from the more-info sheet ([#1268](https://github.com/yschimke/homeassistant-remotecompose/issues/1268)) ([1932c54](https://github.com/yschimke/homeassistant-remotecompose/commit/1932c54f1e2677ce8d2a1c13d446410933431e9e))
* **wear:** every card style designs its container, and readings fill it ([#1269](https://github.com/yschimke/homeassistant-remotecompose/issues/1269)) ([9d4afa5](https://github.com/yschimke/homeassistant-remotecompose/commit/9d4afa5dc48e423513c85dcc29d332f41fb597ee))
* **widget:** edit a placed widget from its launcher long-press ([#1272](https://github.com/yschimke/homeassistant-remotecompose/issues/1272)) ([e8e361e](https://github.com/yschimke/homeassistant-remotecompose/commit/e8e361ea6a009988b9fc3612da5eca68896ed484))

## [0.1.68](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.67...v0.1.68) (2026-10-26)


### Features

* **cameras:** refresh dashboard cameras every 5 s, live view in more-info ([#1266](https://github.com/yschimke/homeassistant-remotecompose/issues/1266)) ([e287cd7](https://github.com/yschimke/homeassistant-remotecompose/commit/e287cd7e68c20d14f4721bbdb338b61a8f161969))
* load weather forecasts, and history on Android, for data cards ([#1257](https://github.com/yschimke/homeassistant-remotecompose/issues/1257)) ([826e0f7](https://github.com/yschimke/homeassistant-remotecompose/commit/826e0f78ffb7793a26846847604a058650126fd5))
* **wear:** give each card style its own Wear container background ([#1267](https://github.com/yschimke/homeassistant-remotecompose/issues/1267)) ([6cb9d77](https://github.com/yschimke/homeassistant-remotecompose/commit/6cb9d7721c25fc81ed50a152029868d683a8c066))


### Bug Fixes

* keep Wear dark and follow system dynamic colors ([#1262](https://github.com/yschimke/homeassistant-remotecompose/issues/1262)) ([7c394bd](https://github.com/yschimke/homeassistant-remotecompose/commit/7c394bd61010547122fb535dd43a8f06443e9b8a))
* make Wear follow mobile theme and card designs ([#1260](https://github.com/yschimke/homeassistant-remotecompose/issues/1260)) ([ee93eaa](https://github.com/yschimke/homeassistant-remotecompose/commit/ee93eaab718e203232e14b0fc08ed763e6d29b47))
* reconcile phone and Wear widgets with what the system has placed ([#1265](https://github.com/yschimke/homeassistant-remotecompose/issues/1265)) ([d201ef6](https://github.com/yschimke/homeassistant-remotecompose/commit/d201ef6b7b7e28fd39a8e4f28ee7549461685b49))

## [0.1.67](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.66...v0.1.67) (2026-10-25)


### Features

* **app-ui:** drop the footer; Settings in the header, card style kept as a setting ([#1247](https://github.com/yschimke/homeassistant-remotecompose/issues/1247)) ([ee49be2](https://github.com/yschimke/homeassistant-remotecompose/commit/ee49be261029cabb4aee7ea9f124f22472c42bb4))
* **designs:** key tiles by colour and state glyph, and gauges with a needle ([#1248](https://github.com/yschimke/homeassistant-remotecompose/issues/1248)) ([b85b99e](https://github.com/yschimke/homeassistant-remotecompose/commit/b85b99e112e728da5c52a33e544c434af8fa8a24))
* draw Remote Compose and custom designed cards from templates on every host ([#1241](https://github.com/yschimke/homeassistant-remotecompose/issues/1241)) ([81346af](https://github.com/yschimke/homeassistant-remotecompose/commit/81346af0af116ecb6a5c7ea0e74f7b53408e7ddf))
* **notifications:** deliver Home Assistant notifications through an FCM push relay ([#1242](https://github.com/yschimke/homeassistant-remotecompose/issues/1242)) ([64e6fe9](https://github.com/yschimke/homeassistant-remotecompose/commit/64e6fe9752b6b5c3854a5fba2fa942f616754504))
* **notifications:** post Home Assistant notifications natively on the watch ([#1235](https://github.com/yschimke/homeassistant-remotecompose/issues/1235)) ([a15347e](https://github.com/yschimke/homeassistant-remotecompose/commit/a15347e0dedfc8e081d8e71f32973c9e5dcdcfef))
* **notifications:** silent FCM wakes; notification content stays in Home Assistant ([#1251](https://github.com/yschimke/homeassistant-remotecompose/issues/1251)) ([e51743d](https://github.com/yschimke/homeassistant-remotecompose/commit/e51743dcc8466c6376536387efe61e8bdb660505))
* **panel:** draw history graphs, maps, weather and logbooks from card designs ([#1254](https://github.com/yschimke/homeassistant-remotecompose/issues/1254)) ([50489f3](https://github.com/yschimke/homeassistant-remotecompose/commit/50489f3683250d65c215f26e1b82a41996a9573c))
* post Home Assistant notifications, bridged to the watch with a live card ([#1224](https://github.com/yschimke/homeassistant-remotecompose/issues/1224)) ([a4fd8a9](https://github.com/yschimke/homeassistant-remotecompose/commit/a4fd8a96afe09032cea3fec31cbbc775e280cbaf))
* restore private Home Assistant sessions from Wasmo ([#1240](https://github.com/yschimke/homeassistant-remotecompose/issues/1240)) ([cf36127](https://github.com/yschimke/homeassistant-remotecompose/commit/cf361279c33afe6a84e7754a1b3da8826d9db4ad))
* sync Terrazzo usage settings with Wasmo app services ([#1228](https://github.com/yschimke/homeassistant-remotecompose/issues/1228)) ([d5095c8](https://github.com/yschimke/homeassistant-remotecompose/commit/d5095c8541bb1f0dea341ea39950e3ab6e7a97e3))
* **wear:** card details screen with a 24-hour history chart ([#1226](https://github.com/yschimke/homeassistant-remotecompose/issues/1226)) ([f228a18](https://github.com/yschimke/homeassistant-remotecompose/commit/f228a18075110f4f6cc56d673224fbb77e79e717))
* **wear:** full-size cards, every entity's chart and live attributes in details ([#1231](https://github.com/yschimke/homeassistant-remotecompose/issues/1231)) ([fe06e21](https://github.com/yschimke/homeassistant-remotecompose/commit/fe06e21c8c10b769c14f1934b94be08d64c7608d))


### Bug Fixes

* delay transient mobile connection errors ([#1237](https://github.com/yschimke/homeassistant-remotecompose/issues/1237)) ([26dcf7c](https://github.com/yschimke/homeassistant-remotecompose/commit/26dcf7c8a751897465283a133b3f3a2b58c1d95c))
* **deps:** update dependency androidx.wear:wear-remote-interactions to v1.2.0 ([#1230](https://github.com/yschimke/homeassistant-remotecompose/issues/1230)) ([7163cd4](https://github.com/yschimke/homeassistant-remotecompose/commit/7163cd43a7c56802356758620ed889ed994507f2))
* **deps:** update dependency ch.qos.logback:logback-classic to v1.6.6 ([#1238](https://github.com/yschimke/homeassistant-remotecompose/issues/1238)) ([c53e855](https://github.com/yschimke/homeassistant-remotecompose/commit/c53e85575a614c9e4213d4df83366388b10a57a9))
* **home-assistant:** give each release its own panel and renderer URLs ([#1239](https://github.com/yschimke/homeassistant-remotecompose/issues/1239)) ([1199c23](https://github.com/yschimke/homeassistant-remotecompose/commit/1199c23b289d91e951c684539b86800e3d7e9134))
* **notifications:** keep the watch's notification to standard fields ([#1232](https://github.com/yschimke/homeassistant-remotecompose/issues/1232)) ([76da42f](https://github.com/yschimke/homeassistant-remotecompose/commit/76da42fd35c350c146955e9535ff60576b10d8f5))
* **panel:** render markdown links and images, and skip design lookups for missing entities ([#1249](https://github.com/yschimke/homeassistant-remotecompose/issues/1249)) ([81fe83d](https://github.com/yschimke/homeassistant-remotecompose/commit/81fe83d96cd3bacf60ba76ca754627faddaabfe8))
* show installed designs first and install in background ([#1250](https://github.com/yschimke/homeassistant-remotecompose/issues/1250)) ([ae0b778](https://github.com/yschimke/homeassistant-remotecompose/commit/ae0b7789e84fe0665fba43904e2f5f4d453969cd))
* **wear:** never scale a full-screen card below its layout ([#1234](https://github.com/yschimke/homeassistant-remotecompose/issues/1234)) ([03823b8](https://github.com/yschimke/homeassistant-remotecompose/commit/03823b863862c2cf8d492b6d7f80ba669f1ee7ed))

## [0.1.66](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.65...v0.1.66) (2026-10-25)


### Features

* **app-ui:** ask the design server for each card's design by its exact key ([#1205](https://github.com/yschimke/homeassistant-remotecompose/issues/1205)) ([4f029f2](https://github.com/yschimke/homeassistant-remotecompose/commit/4f029f24d8fb57c9cc8a5d60ee714e917811f420))
* **app-ui:** public Wasmo landing page and installable web app manifest ([#1215](https://github.com/yschimke/homeassistant-remotecompose/issues/1215)) ([263430f](https://github.com/yschimke/homeassistant-remotecompose/commit/263430f6ef255e539f9a712b5d5900afcdc170ae))
* **app-ui:** resolve the exact tile design on the web with a shape hint ([#1210](https://github.com/yschimke/homeassistant-remotecompose/issues/1210)) ([68994b0](https://github.com/yschimke/homeassistant-remotecompose/commit/68994b0cfaab08253ab072d44bf432c8a6a2e712))
* **app:** demos on the connect screen, Designs before Theme, dashboards in the menu ([#1219](https://github.com/yschimke/homeassistant-remotecompose/issues/1219)) ([c38ef31](https://github.com/yschimke/homeassistant-remotecompose/commit/c38ef31a5395c9a3dd6518c282fdd3c7335c314f))
* **app:** launcher icon follows the card design; clear Play pre-launch warnings ([#1216](https://github.com/yschimke/homeassistant-remotecompose/issues/1216)) ([8979062](https://github.com/yschimke/homeassistant-remotecompose/commit/8979062364e94294d1aedf5d69c10022d6c33b5e))
* **app:** ship the built-in card styles' designs, so the app draws with the server down ([#1212](https://github.com/yschimke/homeassistant-remotecompose/issues/1212)) ([421346c](https://github.com/yschimke/homeassistant-remotecompose/commit/421346c8831d4ce5fcaa0dcf93eef6f7c221607c))
* **app:** start with Classic and Home Assistant card styles, install the rest ([#1209](https://github.com/yschimke/homeassistant-remotecompose/issues/1209)) ([80c4c90](https://github.com/yschimke/homeassistant-remotecompose/commit/80c4c90979bc9e690f7218ec20eae93594e16d2b))
* card settings forms in the dashboard editor ([#1206](https://github.com/yschimke/homeassistant-remotecompose/issues/1206)) ([caaa4a3](https://github.com/yschimke/homeassistant-remotecompose/commit/caaa4a3eab1170d96d517c2f29e3fd6ed4c52cb9))
* one-handed gestures and full-screen cards on Wear, lock-mode confirm for risky widgets ([#1222](https://github.com/yschimke/homeassistant-remotecompose/issues/1222)) ([69c06eb](https://github.com/yschimke/homeassistant-remotecompose/commit/69c06ebda3e22bbabccb632af9bdda9552b4680a))
* **wear:** launcher icon follows the watch's card style ([#1220](https://github.com/yschimke/homeassistant-remotecompose/issues/1220)) ([6160c35](https://github.com/yschimke/homeassistant-remotecompose/commit/6160c35f52ff5272a166c8a2614b3f5323fae7a2))


### Bug Fixes

* ship native debug symbols in Play bundles; turn off Analytics ad-id collection ([#1213](https://github.com/yschimke/homeassistant-remotecompose/issues/1213)) ([c2d3a4a](https://github.com/yschimke/homeassistant-remotecompose/commit/c2d3a4a81d4d6321e40feaca5f0f6012845736eb))
* **widget:** install the whole section, a row/column, or one cell ([#1211](https://github.com/yschimke/homeassistant-remotecompose/issues/1211)) ([7c20243](https://github.com/yschimke/homeassistant-remotecompose/commit/7c202437f8abb04b4dc7b4dcb574227f6ace2713))


### Performance Improvements

* **card-designs:** draw the library's previews in one worker process per core ([#1223](https://github.com/yschimke/homeassistant-remotecompose/issues/1223)) ([0e0ee03](https://github.com/yschimke/homeassistant-remotecompose/commit/0e0ee03a61ad7864eaddca859c20396defc4f028))

## [0.1.65](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.64...v0.1.65) (2026-10-25)


### Features

* ask an agent from the phone and panel through integration edit sessions ([#1196](https://github.com/yschimke/homeassistant-remotecompose/issues/1196)) ([9fa4470](https://github.com/yschimke/homeassistant-remotecompose/commit/9fa447075aa8a14a200375f9d1fe1cdd52beec36))
* **card-designs:** generate the card design library on the JVM ([#1197](https://github.com/yschimke/homeassistant-remotecompose/issues/1197)) ([694fa7d](https://github.com/yschimke/homeassistant-remotecompose/commit/694fa7d26ae8dd514bb342fc1cb3fdf0e1c6a816))
* **design-server:** capture designs by key, and resolve cards exactly from their states ([#1199](https://github.com/yschimke/homeassistant-remotecompose/issues/1199)) ([bace67f](https://github.com/yschimke/homeassistant-remotecompose/commit/bace67f3d41763bc4ddb09c7de5083f6171e3742))
* full dashboard editor in the panel and desktop app ([#1201](https://github.com/yschimke/homeassistant-remotecompose/issues/1201)) ([15f5bc3](https://github.com/yschimke/homeassistant-remotecompose/commit/15f5bc300ac2992a81ae056bb58aab26fcaf11ef))
* take card designs only from the design server ([#1203](https://github.com/yschimke/homeassistant-remotecompose/issues/1203)) ([521efbc](https://github.com/yschimke/homeassistant-remotecompose/commit/521efbc3eda63865f446fb59389d30b4bee7eff1))


### Bug Fixes

* **app-ui:** package terrazzo.wasmo without directory entries ([#1204](https://github.com/yschimke/homeassistant-remotecompose/issues/1204)) ([4076430](https://github.com/yschimke/homeassistant-remotecompose/commit/4076430deaf9c97e687ba749bbad638ab687ef71))
* **design-server:** ship one runtime jar each, and keep blobs keys still share ([#1202](https://github.com/yschimke/homeassistant-remotecompose/issues/1202)) ([6b1313e](https://github.com/yschimke/homeassistant-remotecompose/commit/6b1313ef66917d14d538cb9e905e0aa3056dc1fe))

## [0.1.64](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.63...v0.1.64) (2026-10-24)


### Features

* **app-ui:** log card designs the library couldn't match exactly ([#1192](https://github.com/yschimke/homeassistant-remotecompose/issues/1192)) ([e3b4e26](https://github.com/yschimke/homeassistant-remotecompose/commit/e3b4e26c61b13376da24ab4157f6559069ec7909))
* **app-ui:** theme the web app with the card style and HA, footer navigation and full screen ([#1189](https://github.com/yschimke/homeassistant-remotecompose/issues/1189)) ([121f327](https://github.com/yschimke/homeassistant-remotecompose/commit/121f327499a4178119b21c4a92e6389340d44663))
* **app:** keep phone dashboard editing light, and point further editing at the integration ([#1175](https://github.com/yschimke/homeassistant-remotecompose/issues/1175)) ([9ce7dac](https://github.com/yschimke/homeassistant-remotecompose/commit/9ce7dacd7f89f66121d4840d8a1cd192185f2bea))
* build the card stack for wasmJs and iOS ([#1191](https://github.com/yschimke/homeassistant-remotecompose/issues/1191)) ([0aa0272](https://github.com/yschimke/homeassistant-remotecompose/commit/0aa02728c8ea47ea4cf39fd1ab10c01dc510b7ac))
* card styles that theme the whole app; skinned card actions sheet ([#1177](https://github.com/yschimke/homeassistant-remotecompose/issues/1177)) ([7beae9b](https://github.com/yschimke/homeassistant-remotecompose/commit/7beae9b0a35c9a1ea685a06e3749cc2252b083fd))
* **ha-cards-catalog:** make the card design renderer multiplatform ([#1193](https://github.com/yschimke/homeassistant-remotecompose/issues/1193)) ([6256d4a](https://github.com/yschimke/homeassistant-remotecompose/commit/6256d4a4e29cdb0d2e134ca63612eaa9312b518d))
* **integration:** dashboard edit sessions, where agents draft and people apply ([#1178](https://github.com/yschimke/homeassistant-remotecompose/issues/1178)) ([0760739](https://github.com/yschimke/homeassistant-remotecompose/commit/0760739e456f71d72ac4beaa0f066aa6ce4a3365))
* **rc-converter:** draw the Bambu Lab cards from their designs ([#1171](https://github.com/yschimke/homeassistant-remotecompose/issues/1171)) ([b6f81aa](https://github.com/yschimke/homeassistant-remotecompose/commit/b6f81aa4cb1ae9f3cd723343b5c393192b3b3e74))
* skinned more-info sheet with history chart ([#1172](https://github.com/yschimke/homeassistant-remotecompose/issues/1172)) ([8cc2138](https://github.com/yschimke/homeassistant-remotecompose/commit/8cc213855e0895dbe83ffdd8b7c859c3e8fe8708))


### Bug Fixes

* **deps:** update compose-ai-tools ([#1174](https://github.com/yschimke/homeassistant-remotecompose/issues/1174)) ([6db96b9](https://github.com/yschimke/homeassistant-remotecompose/commit/6db96b98c2bd9bc27838c7e3f37594f92a16e8c3))
* **deps:** update compose-ai-tools ([#1185](https://github.com/yschimke/homeassistant-remotecompose/issues/1185)) ([c1e3b13](https://github.com/yschimke/homeassistant-remotecompose/commit/c1e3b134fe5d0f0adc590319294f0f1db178784e))
* **deps:** update rc-players to 2.18.0 ([#1187](https://github.com/yschimke/homeassistant-remotecompose/issues/1187)) ([8cbdc75](https://github.com/yschimke/homeassistant-remotecompose/commit/8cbdc75f44d6dcf5403cd8f11499d709b86a6f9e))
* **hacs:** publish HACS releases from the -out repository ([#1188](https://github.com/yschimke/homeassistant-remotecompose/issues/1188)) ([7dbd849](https://github.com/yschimke/homeassistant-remotecompose/commit/7dbd849705958accf3b6f9c57d57821ecc334700))
* **rc-components:** draw the IKEA key chrome once on arc dial steppers ([#1184](https://github.com/yschimke/homeassistant-remotecompose/issues/1184)) ([6fd494f](https://github.com/yschimke/homeassistant-remotecompose/commit/6fd494fb29ae170f0158217f86fcbd087807df3b))

## [0.1.63](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.62...v0.1.63) (2026-10-24)


### Features

* **app:** edit dashboards on the phone, with a live grid editor and agent handoff ([#1162](https://github.com/yschimke/homeassistant-remotecompose/issues/1162)) ([3199dad](https://github.com/yschimke/homeassistant-remotecompose/commit/3199dad57c3a4454b2da1d2b0885f752db161fe4))
* close the offline-first gaps, image refresh rules and live camera mode ([#1145](https://github.com/yschimke/homeassistant-remotecompose/issues/1145)) ([7529ad0](https://github.com/yschimke/homeassistant-remotecompose/commit/7529ad03c3bb7412e86f04c21d3ff4749ddd6ad4))
* measure in-app card rebuilds on live data ([#1155](https://github.com/yschimke/homeassistant-remotecompose/issues/1155)) ([111ed52](https://github.com/yschimke/homeassistant-remotecompose/commit/111ed52148cfafc71f3df95fa27fb11c91f362dd))
* **rc-converter:** draw the alarm-panel, map and picture-elements cards from their designs ([#1166](https://github.com/yschimke/homeassistant-remotecompose/issues/1166)) ([6a37c28](https://github.com/yschimke/homeassistant-remotecompose/commit/6a37c28be19f6e71600510b3db6d1d06ee5ceea9))
* **rc-converter:** draw the area and media-control cards from their designs ([#1164](https://github.com/yschimke/homeassistant-remotecompose/issues/1164)) ([be5895c](https://github.com/yschimke/homeassistant-remotecompose/commit/be5895c2a4aedd3cf24e707e76f91539937e68ff))
* **rc-converter:** draw the clock card from clock.uid ([#1154](https://github.com/yschimke/homeassistant-remotecompose/issues/1154)) ([72977a9](https://github.com/yschimke/homeassistant-remotecompose/commit/72977a9c50a051686ac5efa8dd402fe03a7fd52a))
* **rc-converter:** draw the entities and weather-forecast cards from their designs ([#1168](https://github.com/yschimke/homeassistant-remotecompose/issues/1168)) ([6c2c23d](https://github.com/yschimke/homeassistant-remotecompose/commit/6c2c23d57c950f753f568a947992c1e38e8a80a2))
* **rc-converter:** draw the gauge and statistic cards from their designs ([#1160](https://github.com/yschimke/homeassistant-remotecompose/issues/1160)) ([7f6bb06](https://github.com/yschimke/homeassistant-remotecompose/commit/7f6bb06cf06f752c9921662ee3f99a2c79f60e67))
* **rc-converter:** draw the glance card from glance.uid ([#1152](https://github.com/yschimke/homeassistant-remotecompose/issues/1152)) ([bcbaed6](https://github.com/yschimke/homeassistant-remotecompose/commit/bcbaed640ee9ea5af7d9d1a6d11cef168316f7fe))
* **rc-converter:** draw the heading card from heading.uid ([#1150](https://github.com/yschimke/homeassistant-remotecompose/issues/1150)) ([50b34f2](https://github.com/yschimke/homeassistant-remotecompose/commit/50b34f2a26866f0763b2035ab9a1064e6c6eb647))
* **rc-converter:** draw the history-graph, statistics-graph and markdown cards from their designs ([#1165](https://github.com/yschimke/homeassistant-remotecompose/issues/1165)) ([7047faa](https://github.com/yschimke/homeassistant-remotecompose/commit/7047faa4d92aadaa7809e623124747a3dde93795))
* **rc-converter:** draw the logbook, calendar and to-do list cards from their designs ([#1163](https://github.com/yschimke/homeassistant-remotecompose/issues/1163)) ([bc2f839](https://github.com/yschimke/homeassistant-remotecompose/commit/bc2f839a45bd6e4449a45c5ea1caaccad51f428b))
* **rc-converter:** draw the picture cards from their designs ([#1156](https://github.com/yschimke/homeassistant-remotecompose/issues/1156)) ([3fdd452](https://github.com/yschimke/homeassistant-remotecompose/commit/3fdd452405e486566d4c7b9ba3488161db1ab3c5))
* **rc-converter:** draw the sensor card from sensor.uid, and keep migrated cards migrated ([#1144](https://github.com/yschimke/homeassistant-remotecompose/issues/1144)) ([ca297a7](https://github.com/yschimke/homeassistant-remotecompose/commit/ca297a73859b28646b242530b3649c3d99e16878))
* **rc-converter:** draw the thermostat, humidifier and light cards from their designs ([#1158](https://github.com/yschimke/homeassistant-remotecompose/issues/1158)) ([a93d006](https://github.com/yschimke/homeassistant-remotecompose/commit/a93d0060fc9ad9b02e73ae8077707051f59110c5))
* **rc-converter:** draw the vertical-stack, horizontal-stack and grid cards from their designs ([#1169](https://github.com/yschimke/homeassistant-remotecompose/issues/1169)) ([a926de7](https://github.com/yschimke/homeassistant-remotecompose/commit/a926de7546c892c97a2f8e469d163df6bba92e1a))
* **wear:** run watch card taps through the phone, and open the app from a Wear widget tap ([#1151](https://github.com/yschimke/homeassistant-remotecompose/issues/1151)) ([6b3dffc](https://github.com/yschimke/homeassistant-remotecompose/commit/6b3dffcd2e8077183067059dc401b6328f4fe740))
* **widget:** open a widget's more-info and navigate taps on their target ([#1148](https://github.com/yschimke/homeassistant-remotecompose/issues/1148)) ([7b3504e](https://github.com/yschimke/homeassistant-remotecompose/commit/7b3504e4756de4243ee5f543c6967188a7af104a))


### Bug Fixes

* **a11y:** give the dial steppers 48 dp touch targets and labels ([#1142](https://github.com/yschimke/homeassistant-remotecompose/issues/1142)) ([b221a6a](https://github.com/yschimke/homeassistant-remotecompose/commit/b221a6a1f25f08fe605dbdd00f2eb66c877a3b3d))
* **deps:** update compose-ai-tools ([#1143](https://github.com/yschimke/homeassistant-remotecompose/issues/1143)) ([89b923d](https://github.com/yschimke/homeassistant-remotecompose/commit/89b923df6cfd1db5ae1c12e6d819a6eab91af5bc))
* **deps:** update compose-ai-tools ([#1159](https://github.com/yschimke/homeassistant-remotecompose/issues/1159)) ([8e5f977](https://github.com/yschimke/homeassistant-remotecompose/commit/8e5f9770e31bf8266b0ab2b9f3a6bdcd7e491df8))
* keep weighted rows inside their width, and an inline tile's stepper readable ([#1153](https://github.com/yschimke/homeassistant-remotecompose/issues/1153)) ([872f851](https://github.com/yschimke/homeassistant-remotecompose/commit/872f8515677d585d58c4775f586453042afd86f5))
* no flicker or main-thread capture when a card on screen rebuilds ([#1157](https://github.com/yschimke/homeassistant-remotecompose/issues/1157)) ([9959731](https://github.com/yschimke/homeassistant-remotecompose/commit/99597312ef646d19e88cf39ea5d4921883448f14))
* **rc-converter:** capture card design templates under a pinned clock ([#1161](https://github.com/yschimke/homeassistant-remotecompose/issues/1161)) ([985d1e3](https://github.com/yschimke/homeassistant-remotecompose/commit/985d1e385e81ef94a4cbdfb37a0a05f6bafd143b))
* stack the ARM buttons on a two-column alarm panel widget ([#1141](https://github.com/yschimke/homeassistant-remotecompose/issues/1141)) ([c271bd6](https://github.com/yschimke/homeassistant-remotecompose/commit/c271bd6736e9f420b8b410ceb9ade4bf2af3f19b))

## [0.1.62](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.61...v0.1.62) (2026-10-23)


### Features

* **app:** install skins before a card can use them ([#1125](https://github.com/yschimke/homeassistant-remotecompose/issues/1125)) ([8655ddc](https://github.com/yschimke/homeassistant-remotecompose/commit/8655ddcf7de830f33bb9a9309f904846540f9314))
* apply the card information hierarchy to thermostat, humidifier and 1×1 widgets ([#1132](https://github.com/yschimke/homeassistant-remotecompose/issues/1132)) ([7c6f262](https://github.com/yschimke/homeassistant-remotecompose/commit/7c6f262ff1fe4535162f7f42d0fa885e2b6f1ec6))
* **app:** say what kind of card each home screen widget draws ([#1128](https://github.com/yschimke/homeassistant-remotecompose/issues/1128)) ([771cbe2](https://github.com/yschimke/homeassistant-remotecompose/commit/771cbe207a08cf476f5725e2ad854202c20781b3))
* **app:** ship the default style's card designs as a fallback under the server's ([#1133](https://github.com/yschimke/homeassistant-remotecompose/issues/1133)) ([148f74f](https://github.com/yschimke/homeassistant-remotecompose/commit/148f74f70faf39713b983a546229ada4e1192ccf))
* choose a card's design per card, by stable design id ([#1115](https://github.com/yschimke/homeassistant-remotecompose/issues/1115)) ([a7c49b6](https://github.com/yschimke/homeassistant-remotecompose/commit/a7c49b6468902f7915b217a5fc05aabd1e7012e7))
* **design-server:** edit library card designs in UI Builder and import them back ([#1114](https://github.com/yschimke/homeassistant-remotecompose/issues/1114)) ([0e75cd5](https://github.com/yschimke/homeassistant-remotecompose/commit/0e75cd53245cff080455d0066d5f18ce3cfc46fd))
* make every card player an error boundary ([#1121](https://github.com/yschimke/homeassistant-remotecompose/issues/1121)) ([63924b1](https://github.com/yschimke/homeassistant-remotecompose/commit/63924b1fd272f34fd4aa755af2b40b2a55ceac81))
* memory benchmarks for phone and watch, and trim-memory support ([#1136](https://github.com/yschimke/homeassistant-remotecompose/issues/1136)) ([ea3b040](https://github.com/yschimke/homeassistant-remotecompose/commit/ea3b0408555c00861f87ee83dfdacd342adaa5c2))
* offline-first phone and watch, and cache-trim analytics ([#1140](https://github.com/yschimke/homeassistant-remotecompose/issues/1140)) ([3cebdc7](https://github.com/yschimke/homeassistant-remotecompose/commit/3cebdc77133789cd1748867f0aa4aaa9ba16641f))
* preview card styles and library designs on approximate Wear watch screens ([#1119](https://github.com/yschimke/homeassistant-remotecompose/issues/1119)) ([beefb9f](https://github.com/yschimke/homeassistant-remotecompose/commit/beefb9f9ba8b9fc95804c9d9f009371678f95f88))
* **rc-converter:** draw the button card from button.uid ([#1135](https://github.com/yschimke/homeassistant-remotecompose/issues/1135)) ([5eb432b](https://github.com/yschimke/homeassistant-remotecompose/commit/5eb432b8f83742f8cfb16a7ea4ab7cae103819c1))
* **rc-converter:** draw the entity card from entity.uid ([#1139](https://github.com/yschimke/homeassistant-remotecompose/issues/1139)) ([9a88731](https://github.com/yschimke/homeassistant-remotecompose/commit/9a88731e32659d984d56a4d89fc523884786ce44))
* **rc-converter:** draw the tile from tile.uid and put its parts on UI Builder's shelf ([#1117](https://github.com/yschimke/homeassistant-remotecompose/issues/1117)) ([32bba07](https://github.com/yschimke/homeassistant-remotecompose/commit/32bba074ad6299de70967808afb1fd5655596d07))
* start in safe mode after a crash and check cards off-screen first ([#1124](https://github.com/yschimke/homeassistant-remotecompose/issues/1124)) ([f9256ee](https://github.com/yschimke/homeassistant-remotecompose/commit/f9256ee900bd0cb1f53eb34ca13878b325dc7f7f))
* **wear:** don't offer a small-only card for a Large widget ([#1134](https://github.com/yschimke/homeassistant-remotecompose/issues/1134)) ([bbce321](https://github.com/yschimke/homeassistant-remotecompose/commit/bbce3210099289609ca54beb436e823cab33c14d))
* **wear:** name the entity in Small Button and Light widgets ([#1130](https://github.com/yschimke/homeassistant-remotecompose/issues/1130)) ([3671214](https://github.com/yschimke/homeassistant-remotecompose/commit/36712140df1bfdf163e03dc40bbddad934d6fd16))
* **widget:** run alarm panel taps and entity-less service calls from launcher widgets ([#1146](https://github.com/yschimke/homeassistant-remotecompose/issues/1146)) ([4fb883a](https://github.com/yschimke/homeassistant-remotecompose/commit/4fb883a28833e748da3c409259531bb6a055a3f8))


### Bug Fixes

* **app:** don't call a widget's -card type a "card card" ([#1129](https://github.com/yschimke/homeassistant-remotecompose/issues/1129)) ([f4dd8d2](https://github.com/yschimke/homeassistant-remotecompose/commit/f4dd8d20f7d0f31442de459397dc197a7591a60c))
* polish launcher widget sizes for dials, gauge, statistic and alarm panel ([#1138](https://github.com/yschimke/homeassistant-remotecompose/issues/1138)) ([f6f976b](https://github.com/yschimke/homeassistant-remotecompose/commit/f6f976bc5b16ef986d6fd04f4d01c318c4be8328))
* **previews:** size the thermostat and entity-filter previews to their cards ([#1126](https://github.com/yschimke/homeassistant-remotecompose/issues/1126)) ([f4f1159](https://github.com/yschimke/homeassistant-remotecompose/commit/f4f11590ca6a40a52c3b32f636035763588a2bdb))

## [0.1.61](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.60...v0.1.61) (2026-10-23)


### Features

* **card-designs:** draw UI Builder card designs in-repo, starting with the tile ([#1106](https://github.com/yschimke/homeassistant-remotecompose/issues/1106)) ([a2d07ee](https://github.com/yschimke/homeassistant-remotecompose/commit/a2d07eec6cab06eaeba0553dc523634fe4bb0158))
* **wear:** choose a Wear widget's card on the watch, not the phone ([#1113](https://github.com/yschimke/homeassistant-remotecompose/issues/1113)) ([1c6c31a](https://github.com/yschimke/homeassistant-remotecompose/commit/1c6c31af71366b1c5d55a634723e0b73a26511ad))
* **wear:** draw the Wear app's cards in their widget's frame ([#1105](https://github.com/yschimke/homeassistant-remotecompose/issues/1105)) ([b70a81b](https://github.com/yschimke/homeassistant-remotecompose/commit/b70a81ba1f0b8513f514288be9ba91b515bc4347))


### Bug Fixes

* **deps:** update compose-multiplatform to v1.13.0-beta01 ([#1108](https://github.com/yschimke/homeassistant-remotecompose/issues/1108)) ([5c5420a](https://github.com/yschimke/homeassistant-remotecompose/commit/5c5420a7c4f1e2853ab49f540ae54f231d045d99))
* **deps:** update dependency org.jetbrains.androidx.navigation3:navigation3-ui to v1.2.0 ([#1110](https://github.com/yschimke/homeassistant-remotecompose/issues/1110)) ([354db61](https://github.com/yschimke/homeassistant-remotecompose/commit/354db6159950d01eae5508f0ddcd25ddc8ece0f8))
* **design-server:** don't clip card previews with rounded containers ([#1104](https://github.com/yschimke/homeassistant-remotecompose/issues/1104)) ([3eed586](https://github.com/yschimke/homeassistant-remotecompose/commit/3eed58626cfa4afe5e03df5519667ac5e7706ff5))
* don't long-press a card during a slow drag ([#1096](https://github.com/yschimke/homeassistant-remotecompose/issues/1096)) ([a334776](https://github.com/yschimke/homeassistant-remotecompose/commit/a3347767c9e510d7f63f27e2370ab9cbd9cd0510))
* **rc-converter:** drop RemoteSizeBreakpoint's transparent forcing text; capture the gauge at its preview width ([#1099](https://github.com/yschimke/homeassistant-remotecompose/issues/1099)) ([5f602c5](https://github.com/yschimke/homeassistant-remotecompose/commit/5f602c549d02736554a3bc2d513e832204ffc081))
* **wear:** read a kept widget card's values when the phone stops sending them ([#1116](https://github.com/yschimke/homeassistant-remotecompose/issues/1116)) ([da81090](https://github.com/yschimke/homeassistant-remotecompose/commit/da810909dba820c5b60e3b59db7e81df6714257f))
* **wear:** recapture a Wear app card's template when its toggle turns on or off ([#1109](https://github.com/yschimke/homeassistant-remotecompose/issues/1109)) ([8fe560f](https://github.com/yschimke/homeassistant-remotecompose/commit/8fe560f767ea4a550c57fb0eff8d9be2eeb1b038))


### Performance Improvements

* draw the dashboard, with its cards, as the first frame ([#1097](https://github.com/yschimke/homeassistant-remotecompose/issues/1097)) ([2f438f5](https://github.com/yschimke/homeassistant-remotecompose/commit/2f438f5bdda82daad50ebf8737e4119d2ccf1a37))
* **wear:** first frame is the pinned list; benchmark real cards ([#1102](https://github.com/yschimke/homeassistant-remotecompose/issues/1102)) ([087eff8](https://github.com/yschimke/homeassistant-remotecompose/commit/087eff8aeb162aa14eab09030dc9906f51c9187c))
* **wear:** minify the release build with R8 ([#1112](https://github.com/yschimke/homeassistant-remotecompose/issues/1112)) ([724b943](https://github.com/yschimke/homeassistant-remotecompose/commit/724b943ff876b848bdd1f8c0773e5a66468307f2))

## [0.1.60](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.59...v0.1.60) (2026-10-23)


### Features

* **wear:** instantiate a server Wear design that names its container frame ([#1077](https://github.com/yschimke/homeassistant-remotecompose/issues/1077)) ([0492403](https://github.com/yschimke/homeassistant-remotecompose/commit/049240303b587a1f9a18c6f247e750ce57d999d6))
* **wear:** reframe a phone card design into the Wear container, centred ([#1084](https://github.com/yschimke/homeassistant-remotecompose/issues/1084)) ([d155e18](https://github.com/yschimke/homeassistant-remotecompose/commit/d155e18d00b4810ea9d97d09ca52f205276e644b))
* **widgets:** fit Wear and launcher widgets to their space, preview widgets per host ([#1090](https://github.com/yschimke/homeassistant-remotecompose/issues/1090)) ([86099d3](https://github.com/yschimke/homeassistant-remotecompose/commit/86099d3807770fcd4ca624d29402382f96550069))
* **widgets:** scale launcher widget cards up and down with their size ([#1081](https://github.com/yschimke/homeassistant-remotecompose/issues/1081)) ([56bf761](https://github.com/yschimke/homeassistant-remotecompose/commit/56bf761f6cd55029f929abe9a67c95bd864a14f8))


### Bug Fixes

* AMS spools share their row; a Wear grid shows every cell ([#1087](https://github.com/yschimke/homeassistant-remotecompose/issues/1087)) ([e6ee940](https://github.com/yschimke/homeassistant-remotecompose/commit/e6ee940107c4539ba379447cd7546c0933003cba))
* **cards:** fit narrow tiles, picture cards and placeholders in their widgets; name weather conditions ([#1092](https://github.com/yschimke/homeassistant-remotecompose/issues/1092)) ([5482b12](https://github.com/yschimke/homeassistant-remotecompose/commit/5482b1281f51bd502d13dd86ff0f510fb6ee7df2))
* **deps:** update compose-ai-tools ([#1093](https://github.com/yschimke/homeassistant-remotecompose/issues/1093)) ([c1dd8c4](https://github.com/yschimke/homeassistant-remotecompose/commit/c1dd8c471e72ad54ad9e61e1731077d28f8d0c37))
* **deps:** update dependency ee.schimke.composeai:data-render-core to v3.39.0 ([#1094](https://github.com/yschimke/homeassistant-remotecompose/issues/1094)) ([3e09164](https://github.com/yschimke/homeassistant-remotecompose/commit/3e091649aa97790cf3977f9bd1395fe5a7abada3))
* **design-server:** keep Wear widgets that leave their container frame to the watch ([#1080](https://github.com/yschimke/homeassistant-remotecompose/issues/1080)) ([983c7f7](https://github.com/yschimke/homeassistant-remotecompose/commit/983c7f7b37ee0c46a931ef822643c6e6a6e7ef67))

## [0.1.59](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.58...v0.1.59) (2026-10-22)


### Features

* prototype RemoteSectionCardFlow, a section flowed inside one document ([#1066](https://github.com/yschimke/homeassistant-remotecompose/issues/1066)) ([8beef92](https://github.com/yschimke/homeassistant-remotecompose/commit/8beef92e2af5ff97c65d0f9f9be6fbb9ca94ec3b))


### Bug Fixes

* **deps:** update compose-ai-tools ([#1073](https://github.com/yschimke/homeassistant-remotecompose/issues/1073)) ([fdbdf40](https://github.com/yschimke/homeassistant-remotecompose/commit/fdbdf409ab40174e8d46ca5958c1f0048675d0b5))
* **deps:** update dependency ee.schimke.composeai:compose-preview-daemon-bom to v3.22.0 ([#1068](https://github.com/yschimke/homeassistant-remotecompose/issues/1068)) ([34578b0](https://github.com/yschimke/homeassistant-remotecompose/commit/34578b0fd6f9f5f76148d0e7003b218785fa0614))
* **deps:** update dependency ee.schimke.composeai:data-render-core to v3.38.0 ([#1071](https://github.com/yschimke/homeassistant-remotecompose/issues/1071)) ([c11fa38](https://github.com/yschimke/homeassistant-remotecompose/commit/c11fa380b98a8580823ecb9bca6c01690aecf8ad))


### Performance Improvements

* keep a screen of dashboard rows composed around the viewport ([#1065](https://github.com/yschimke/homeassistant-remotecompose/issues/1065)) ([1d0c740](https://github.com/yschimke/homeassistant-remotecompose/commit/1d0c74045d4401d62d42a70f1617b4f3115a99e2))
* let a card's player skip recomposition on data changes ([#1072](https://github.com/yschimke/homeassistant-remotecompose/issues/1072)) ([5b872ec](https://github.com/yschimke/homeassistant-remotecompose/commit/5b872ec44e2eee386a9d9f41021b376a564fb4de))


### Reverts

* drop the dashboard list's cache window ([#1069](https://github.com/yschimke/homeassistant-remotecompose/issues/1069)) ([562f8d8](https://github.com/yschimke/homeassistant-remotecompose/commit/562f8d80e596508e817bebf2be656e206945d943))

## [0.1.58](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.57...v0.1.58) (2026-10-22)


### Features

* add RemoteFlexBox, a Remote Compose port of androidx FlexBox ([#1061](https://github.com/yschimke/homeassistant-remotecompose/issues/1061)) ([f7a92b3](https://github.com/yschimke/homeassistant-remotecompose/commit/f7a92b3735c1733b119c10efd1aa4251c4ddc7db))
* assistant access via Android AppFunctions and an opt-in MCP server ([#1062](https://github.com/yschimke/homeassistant-remotecompose/issues/1062)) ([1989810](https://github.com/yschimke/homeassistant-remotecompose/commit/1989810478071393fc551c9431d1215b19548156))

## [0.1.57](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.56...v0.1.57) (2026-10-22)


### Features

* **wear:** read card values from Home Assistant directly when the phone has none ([#1052](https://github.com/yschimke/homeassistant-remotecompose/issues/1052)) ([f7f6f3b](https://github.com/yschimke/homeassistant-remotecompose/commit/f7f6f3b954ba6d1be8f88d0491ba3e3c54fb8259))
* **web:** package the Wasm web app as a Wasmo app with Home Assistant OAuth sign-in ([#1043](https://github.com/yschimke/homeassistant-remotecompose/issues/1043)) ([aa38120](https://github.com/yschimke/homeassistant-remotecompose/commit/aa38120495e8ea2bbb217839be464c820be88cfc))


### Bug Fixes

* **deps:** hold DataStore at 1.2.1 after a startup hang on 1.3.0 ([#1054](https://github.com/yschimke/homeassistant-remotecompose/issues/1054)) ([aca6b22](https://github.com/yschimke/homeassistant-remotecompose/commit/aca6b228374ea7094fe34258a0c20f5f48287696))
* **deps:** update androidx to v1.3.0 ([#1037](https://github.com/yschimke/homeassistant-remotecompose/issues/1037)) ([08a048e](https://github.com/yschimke/homeassistant-remotecompose/commit/08a048eb75521f0cd369fb15397c7cfae05deb84))
* **deps:** update compose-ai-tools ([#1034](https://github.com/yschimke/homeassistant-remotecompose/issues/1034)) ([e097c0c](https://github.com/yschimke/homeassistant-remotecompose/commit/e097c0c09e40023e9eaf994970964462fd7da8da))
* **deps:** update dependency androidx.compose.material3:material3 to v1.5.0-beta02 ([#1035](https://github.com/yschimke/homeassistant-remotecompose/issues/1035)) ([7ed2deb](https://github.com/yschimke/homeassistant-remotecompose/commit/7ed2deb401f9917044647e55e603944be68a2f79))
* **deps:** update dependency com.google.firebase:firebase-bom to v35 ([#1041](https://github.com/yschimke/homeassistant-remotecompose/issues/1041)) ([2273a4f](https://github.com/yschimke/homeassistant-remotecompose/commit/2273a4f8c1ce984eecec289d4aada57f21c3c26c))
* **deps:** update dependency com.google.firebase:firebase-bom to v35.1.0 ([#1048](https://github.com/yschimke/homeassistant-remotecompose/issues/1048)) ([201f667](https://github.com/yschimke/homeassistant-remotecompose/commit/201f667c84ea38b85d04953846be464a05e096a1))
* **deps:** update dependency ee.schimke.composeai:rc-player-protocol to v2.17.2 ([#1045](https://github.com/yschimke/homeassistant-remotecompose/issues/1045)) ([54235b6](https://github.com/yschimke/homeassistant-remotecompose/commit/54235b6c99b1c32e626006c22521a381e15f9fdf))
* **deps:** update okhttp to v5.5.1 ([#1051](https://github.com/yschimke/homeassistant-remotecompose/issues/1051)) ([a840026](https://github.com/yschimke/homeassistant-remotecompose/commit/a8400265e63e55f740ed2dd6edac248c48c06242))
* **deps:** update remote-compose ([#1036](https://github.com/yschimke/homeassistant-remotecompose/issues/1036)) ([0c42257](https://github.com/yschimke/homeassistant-remotecompose/commit/0c42257abbc5d202e6e6c89167d96557011d6c69))
* stop three crashes reported by Crashlytics ([#1047](https://github.com/yschimke/homeassistant-remotecompose/issues/1047)) ([6fccdd1](https://github.com/yschimke/homeassistant-remotecompose/commit/6fccdd12aa66930afc7c8240f3b8a10accf6c6f2))
* **wear:** give each screen a ScreenScaffold tied to its list ([#1046](https://github.com/yschimke/homeassistant-remotecompose/issues/1046)) ([53d7e76](https://github.com/yschimke/homeassistant-remotecompose/commit/53d7e763b20b4f91103b86667549a10892b6fc15))


### Performance Improvements

* resolve dashboard card templates off the main thread ([#1040](https://github.com/yschimke/homeassistant-remotecompose/issues/1040)) ([6735ba2](https://github.com/yschimke/homeassistant-remotecompose/commit/6735ba2657fae5942414bd946904a4772d508303))

## [0.1.56](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.55...v0.1.56) (2026-10-21)


### Features

* **android:** one focused actions sheet per card ([#1033](https://github.com/yschimke/homeassistant-remotecompose/issues/1033)) ([1a5793c](https://github.com/yschimke/homeassistant-remotecompose/commit/1a5793c38b854f03c1c5aa9c6823e6b251a7c9cf))
* **wear:** one Wear widget template for every container, made concrete on the watch ([#1027](https://github.com/yschimke/homeassistant-remotecompose/issues/1027)) ([fe05750](https://github.com/yschimke/homeassistant-remotecompose/commit/fe05750a623ac541a188dcedc603d6e3cf227159))


### Bug Fixes

* **deps:** update compose-ai-tools ([#1026](https://github.com/yschimke/homeassistant-remotecompose/issues/1026)) ([e9fd967](https://github.com/yschimke/homeassistant-remotecompose/commit/e9fd967aa2adc3d662bdcb9f0a046aaaab0c66ab))
* **deps:** update rc-player-compose to 2.17.1 ([#1032](https://github.com/yschimke/homeassistant-remotecompose/issues/1032)) ([3264269](https://github.com/yschimke/homeassistant-remotecompose/commit/32642698d6a7d994dd01e11267b3bca709ab72a2))
* **wear:** read the watch's values without loading the default dashboard ([#1030](https://github.com/yschimke/homeassistant-remotecompose/issues/1030)) ([a9e26c8](https://github.com/yschimke/homeassistant-remotecompose/commit/a9e26c827ba831a7d83c4afa218bda4061150ce3))

## [0.1.55](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.54...v0.1.55) (2026-10-21)


### Bug Fixes

* **deps:** update compose-ai-tools ([#1009](https://github.com/yschimke/homeassistant-remotecompose/issues/1009)) ([d5320a4](https://github.com/yschimke/homeassistant-remotecompose/commit/d5320a4a474603beb339caefbd9a546e74e90e43))
* **deps:** update compose-ai-tools ([#1025](https://github.com/yschimke/homeassistant-remotecompose/issues/1025)) ([422a2eb](https://github.com/yschimke/homeassistant-remotecompose/commit/422a2ebaac266cda9c0ffcebd2da39e6fb218af7))
* **wear:** have the pinned cards' templates ready before the app opens ([#1021](https://github.com/yschimke/homeassistant-remotecompose/issues/1021)) ([5f84ffb](https://github.com/yschimke/homeassistant-remotecompose/commit/5f84ffbd595f7f0572751e1d913028f7964a3629))
* **wear:** send the watch only the values its cards read ([#1024](https://github.com/yschimke/homeassistant-remotecompose/issues/1024)) ([dc868a6](https://github.com/yschimke/homeassistant-remotecompose/commit/dc868a6ada53c6b54ba7d803287397c460a382b3))

## [0.1.54](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.53...v0.1.54) (2026-10-21)


### Bug Fixes

* **android:** refuse certificates from the CVE-2026-111943 CAs ([#1017](https://github.com/yschimke/homeassistant-remotecompose/issues/1017)) ([a0839ec](https://github.com/yschimke/homeassistant-remotecompose/commit/a0839ec4dc05e0b160704d5e5e7a8654466abc35))
* stop dropping frames when a dashboard section scrolls on screen ([#1016](https://github.com/yschimke/homeassistant-remotecompose/issues/1016)) ([3710973](https://github.com/yschimke/homeassistant-remotecompose/commit/3710973289b9d2482a6e13dd312b3b566a2248e0))

## [0.1.53](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.52...v0.1.53) (2026-10-21)


### Features

* Wear widgets play the card's own design from the design server ([#1013](https://github.com/yschimke/homeassistant-remotecompose/issues/1013)) ([67a62a4](https://github.com/yschimke/homeassistant-remotecompose/commit/67a62a4f6a9749594c2287dd7824aeb697b36027))

## [0.1.52](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.51...v0.1.52) (2026-10-20)


### Features

* roll opt-in card usage out to widgets, desktop and web ([#1006](https://github.com/yschimke/homeassistant-remotecompose/issues/1006)) ([f509e6e](https://github.com/yschimke/homeassistant-remotecompose/commit/f509e6eda1812afa827cbd74712016560e60f1ee))
* **site:** point "Get the app" at the Google Play listing ([#1010](https://github.com/yschimke/homeassistant-remotecompose/issues/1010)) ([e86b901](https://github.com/yschimke/homeassistant-remotecompose/commit/e86b90160b3543a6a2ad15f5f31e2c2d39098116))
* **wear:** report watch crashes to Crashlytics ([#1011](https://github.com/yschimke/homeassistant-remotecompose/issues/1011)) ([bda7138](https://github.com/yschimke/homeassistant-remotecompose/commit/bda713874704fad65767376f2e1329091cb0ab7a))


### Bug Fixes

* render selected Wear cards and refresh design identities ([#1008](https://github.com/yschimke/homeassistant-remotecompose/issues/1008)) ([545be46](https://github.com/yschimke/homeassistant-remotecompose/commit/545be46bf7975de532306c0eacef9ff750077c0e))

## [0.1.51](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.50...v0.1.51) (2026-10-20)


### Features

* **app:** select crash-reporter backend at build time ([#1003](https://github.com/yschimke/homeassistant-remotecompose/issues/1003)) ([e3a4917](https://github.com/yschimke/homeassistant-remotecompose/commit/e3a4917e43d0044beb83f584f5c8069e401504cd))


### Bug Fixes

* **play:** publish only the release variant to Play ([#1002](https://github.com/yschimke/homeassistant-remotecompose/issues/1002)) ([f202bf0](https://github.com/yschimke/homeassistant-remotecompose/commit/f202bf00e6868a70fdde843860b84a85680a5f00))

## [0.1.50](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.49...v0.1.50) (2026-10-20)


### Features

* **home-assistant:** wall-panel mode for the /terrazzo panel ([#998](https://github.com/yschimke/homeassistant-remotecompose/issues/998)) ([6a677f7](https://github.com/yschimke/homeassistant-remotecompose/commit/6a677f79080085880da34d505b4740389c7f694c))
* opt-in template usage counts per app ([#997](https://github.com/yschimke/homeassistant-remotecompose/issues/997)) ([17cc274](https://github.com/yschimke/homeassistant-remotecompose/commit/17cc274e97e0dfc62496f7f89376cf7ac5b7b9ff))


### Bug Fixes

* **deps:** update compose-ai-tools ([#995](https://github.com/yschimke/homeassistant-remotecompose/issues/995)) ([48cf2e9](https://github.com/yschimke/homeassistant-remotecompose/commit/48cf2e9ef3da060b1bde68e3ac19026a561465f5))
* keep the widget preview rendering in the preview host ([#999](https://github.com/yschimke/homeassistant-remotecompose/issues/999)) ([b60046d](https://github.com/yschimke/homeassistant-remotecompose/commit/b60046d68f743a66f4ae034c4fc9a7844817e397))
* stabilise the flaky API 36 instrumented tests ([#996](https://github.com/yschimke/homeassistant-remotecompose/issues/996)) ([86f3811](https://github.com/yschimke/homeassistant-remotecompose/commit/86f3811f530e7301da53484b543e1d01825c5745))

## [0.1.49](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.48...v0.1.49) (2026-10-20)


### Features

* add the generated Wear baseline profile ([#992](https://github.com/yschimke/homeassistant-remotecompose/issues/992)) ([ca3fd01](https://github.com/yschimke/homeassistant-remotecompose/commit/ca3fd01ba5a6b3e6aacb39c423e4608bf3431f2a))
* draw the meter glyph on sensor tiles rendered from card designs ([#990](https://github.com/yschimke/homeassistant-remotecompose/issues/990)) ([1692c52](https://github.com/yschimke/homeassistant-remotecompose/commit/1692c5254e09678c319be2d6823170ba7697ce6c))
* **home-assistant:** add the Remote Compose card's Lovelace resource on setup ([#986](https://github.com/yschimke/homeassistant-remotecompose/issues/986)) ([67fa179](https://github.com/yschimke/homeassistant-remotecompose/commit/67fa1797ee5522033a21940fae59a1543eff014a))
* offer the watch app and Wear widgets from the phone dashboard ([#989](https://github.com/yschimke/homeassistant-remotecompose/issues/989)) ([605b33d](https://github.com/yschimke/homeassistant-remotecompose/commit/605b33d150fb3a468591c1d3a8b9b9a273d519c8))


### Bug Fixes

* dashboard navigate, more-info and markdown links do something ([#988](https://github.com/yschimke/homeassistant-remotecompose/issues/988)) ([2347f60](https://github.com/yschimke/homeassistant-remotecompose/commit/2347f60387e72ce7333ea9a1703fe90587e23cb5))
* **deps:** update dependency ee.schimke.composeai:remote-compose-player-js-dist to v2.17.0 ([#984](https://github.com/yschimke/homeassistant-remotecompose/issues/984)) ([0c2f217](https://github.com/yschimke/homeassistant-remotecompose/commit/0c2f2178d161c1ca9dcd4d922834dc009f398f53))
* find Wear benchmark list rows with slow drags ([#987](https://github.com/yschimke/homeassistant-remotecompose/issues/987)) ([6daccc0](https://github.com/yschimke/homeassistant-remotecompose/commit/6daccc0afdb3dcd7b6107235a496957d31e04df1))
* forget a shown navigation view; keep frontend routes out of views ([#993](https://github.com/yschimke/homeassistant-remotecompose/issues/993)) ([ecd486c](https://github.com/yschimke/homeassistant-remotecompose/commit/ecd486c50b191d92eed142d4e4f722d696416bb6))

## [0.1.48](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.47...v0.1.48) (2026-10-20)


### Features

* baseline profiles and macrobenchmarks for phone and Wear ([#975](https://github.com/yschimke/homeassistant-remotecompose/issues/975)) ([622f0f1](https://github.com/yschimke/homeassistant-remotecompose/commit/622f0f13bcd9a61cab58f4158946b32a6ca94189))
* card style options are the sample card itself ([#978](https://github.com/yschimke/homeassistant-remotecompose/issues/978)) ([e27356a](https://github.com/yschimke/homeassistant-remotecompose/commit/e27356af5288b4df52da831da8b71cbea2665cbd))
* **home-assistant:** set Terrazzo up from the UI instead of YAML ([#983](https://github.com/yschimke/homeassistant-remotecompose/issues/983)) ([7fca14a](https://github.com/yschimke/homeassistant-remotecompose/commit/7fca14a33c7142f1dffc5aaea7ef253e77a4bc72))
* show a sample card per card style in Settings and group settings ([#976](https://github.com/yschimke/homeassistant-remotecompose/issues/976)) ([4886ac1](https://github.com/yschimke/homeassistant-remotecompose/commit/4886ac1808137560c336ee463ec47196282bb0b9))
* **site:** step-by-step Home Assistant install on ha.coo.ee ([#979](https://github.com/yschimke/homeassistant-remotecompose/issues/979)) ([5faba5c](https://github.com/yschimke/homeassistant-remotecompose/commit/5faba5c9e70a4be1ec98f37c1c690178382401d9))


### Bug Fixes

* show current data on a card's first frame, animate only updates ([#980](https://github.com/yschimke/homeassistant-remotecompose/issues/980)) ([e8ff180](https://github.com/yschimke/homeassistant-remotecompose/commit/e8ff180b8329792cb703552ec435187d2ffd7033))
* stabilise the startup and Wear benchmark journeys ([#981](https://github.com/yschimke/homeassistant-remotecompose/issues/981)) ([775862a](https://github.com/yschimke/homeassistant-remotecompose/commit/775862aacedb7a22b3d56b0c28fc24414f44b386))

## [0.1.47](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.46...v0.1.47) (2026-10-19)


### Features

* give every uber theme its own tile, heading, markdown and history graph ([#970](https://github.com/yschimke/homeassistant-remotecompose/issues/970)) ([9456bd3](https://github.com/yschimke/homeassistant-remotecompose/commit/9456bd382590c4333bad120ac8ff4bdc7562bf19))
* **play:** roll releases straight out to internal testing ([#969](https://github.com/yschimke/homeassistant-remotecompose/issues/969)) ([b624a2a](https://github.com/yschimke/homeassistant-remotecompose/commit/b624a2a0dfcd5c7159e447fe863dc97b5cc811a8))


### Bug Fixes

* **deps:** update compose-ai-tools ([#967](https://github.com/yschimke/homeassistant-remotecompose/issues/967)) ([a6b4d83](https://github.com/yschimke/homeassistant-remotecompose/commit/a6b4d83deef896210d86f5b9a14ce331af462b27))

## [0.1.46](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.45...v0.1.46) (2026-10-19)


### Features

* show the four most common cards under every uber theme ([#965](https://github.com/yschimke/homeassistant-remotecompose/issues/965)) ([cab4908](https://github.com/yschimke/homeassistant-remotecompose/commit/cab49088a726314d31434628ae7537d8331aa5c5))


### Bug Fixes

* **android:** hoist the HA session into a ViewModel so it survives rotation ([#956](https://github.com/yschimke/homeassistant-remotecompose/issues/956)) ([cd8b361](https://github.com/yschimke/homeassistant-remotecompose/commit/cd8b3618eeb2dcf8f476284af92f522c2e6c77ec))
* **android:** keep sign-in working when the Activity is recreated mid-login ([#957](https://github.com/yschimke/homeassistant-remotecompose/issues/957)) ([c682401](https://github.com/yschimke/homeassistant-remotecompose/commit/c682401ae5099bbd20dff86dd06fc9a0363ec874))
* **deps:** update compose-ai-tools ([#962](https://github.com/yschimke/homeassistant-remotecompose/issues/962)) ([38c9aea](https://github.com/yschimke/homeassistant-remotecompose/commit/38c9aea751b2e1b945eae1966ef12bfa4f1ecaf2))
* **deps:** update dependency ee.schimke.composeai:data-render-core to v3.37.0 ([#963](https://github.com/yschimke/homeassistant-remotecompose/issues/963)) ([57ccb61](https://github.com/yschimke/homeassistant-remotecompose/commit/57ccb6182175fad610144b09c2f66a4345572b79))
* **deps:** update kotlinx to v1.12.0 ([#964](https://github.com/yschimke/homeassistant-remotecompose/issues/964)) ([3295110](https://github.com/yschimke/homeassistant-remotecompose/commit/329511028207fc4635fdab74f98f8f36bf384fa5))

## [0.1.45](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.44...v0.1.45) (2026-10-19)


### Features

* add built-in Home Assistant Uber theme ([#927](https://github.com/yschimke/homeassistant-remotecompose/issues/927)) ([dd496cd](https://github.com/yschimke/homeassistant-remotecompose/commit/dd496cd9f3ff4a732844a932e019b880ca22ee2d))
* add portable editable message cards and authenticated input actions ([#910](https://github.com/yschimke/homeassistant-remotecompose/issues/910)) ([2e93be0](https://github.com/yschimke/homeassistant-remotecompose/commit/2e93be0a1710a5cf4d963b5994f72f14b52b3949))
* bound shared demo controls and simulate coherent live readings ([#926](https://github.com/yschimke/homeassistant-remotecompose/issues/926)) ([2a66d79](https://github.com/yschimke/homeassistant-remotecompose/commit/2a66d799673bbeece01ffb3bdd858da5de7851eb))
* plan placeholder cards by long-pressing a section; automate Play graphics ([#941](https://github.com/yschimke/homeassistant-remotecompose/issues/941)) ([b95faeb](https://github.com/yschimke/homeassistant-remotecompose/commit/b95faebfd371db0d9e57873ef450a490ad1dcda5))
* **widgets:** run widget toggles and service calls; reproducible design bytes ([#939](https://github.com/yschimke/homeassistant-remotecompose/issues/939)) ([2de8937](https://github.com/yschimke/homeassistant-remotecompose/commit/2de893768f594c2e4052bdb053ee8b7752ae214e))


### Bug Fixes

* **addon:** require ingress or HA token and fix image build ([#940](https://github.com/yschimke/homeassistant-remotecompose/issues/940)) ([f682f9d](https://github.com/yschimke/homeassistant-remotecompose/commit/f682f9d586611f1a2413999250e84456704ad131))
* **android:** build valid base URLs for discovered Home Assistant instances ([#937](https://github.com/yschimke/homeassistant-remotecompose/issues/937)) ([c16675d](https://github.com/yschimke/homeassistant-remotecompose/commit/c16675db77dd9b5fbf5d177698dcdfc808d99816))
* **android:** drop stale dashboard loads ([#950](https://github.com/yschimke/homeassistant-remotecompose/issues/950)) ([ed4049a](https://github.com/yschimke/homeassistant-remotecompose/commit/ed4049a02e05ddb848aaec1c1fa3b3f2300096dd))
* **android:** preload host-density card designs; open the app from widgets ([#930](https://github.com/yschimke/homeassistant-remotecompose/issues/930)) ([a8efa7c](https://github.com/yschimke/homeassistant-remotecompose/commit/a8efa7c6926ba7936a684cab557203edeba86cb1))
* **android:** send the HA bearer to images on the instance origin only ([#946](https://github.com/yschimke/homeassistant-remotecompose/issues/946)) ([7bed10c](https://github.com/yschimke/homeassistant-remotecompose/commit/7bed10cf8a4bb2e12431784559c66f525804c07f))
* **android:** subscribe to live state and refresh HA tokens ([#942](https://github.com/yschimke/homeassistant-remotecompose/issues/942)) ([ef29721](https://github.com/yschimke/homeassistant-remotecompose/commit/ef2972177fa6b967b32d5b0739262ec69dcc1f7a))
* **ci:** publish release assets when release-please is dispatched ([#931](https://github.com/yschimke/homeassistant-remotecompose/issues/931)) ([d35334a](https://github.com/yschimke/homeassistant-remotecompose/commit/d35334af243096fd22381bcd4b0c39de29ad613a))
* **demo:** stop slow sockets stalling the demo gateway ([#943](https://github.com/yschimke/homeassistant-remotecompose/issues/943)) ([93d82e9](https://github.com/yschimke/homeassistant-remotecompose/commit/93d82e98d31d03e9557933ca59b1bda107d3be40))
* **design-server:** cap request bodies, compare tokens in constant time, encode builder URLs ([#949](https://github.com/yschimke/homeassistant-remotecompose/issues/949)) ([bb0bbbe](https://github.com/yschimke/homeassistant-remotecompose/commit/bb0bbbe7c39c95dfc60b4376b024ded9aadb56c4))
* **design-server:** keep the served manifest serial from falling ([#945](https://github.com/yschimke/homeassistant-remotecompose/issues/945)) ([8ff8bff](https://github.com/yschimke/homeassistant-remotecompose/commit/8ff8bffdd566da2d0f8fecd8ac91a71bbf5c0729))
* **design-server:** refuse control characters in sign-in return paths ([#933](https://github.com/yschimke/homeassistant-remotecompose/issues/933)) ([8b88f2b](https://github.com/yschimke/homeassistant-remotecompose/commit/8b88f2bd52825599e626d1bd0e86b96048c330d6))
* **ha-client:** bound the WebSocket handshake and close the socket on failure ([#935](https://github.com/yschimke/homeassistant-remotecompose/issues/935)) ([127c11f](https://github.com/yschimke/homeassistant-remotecompose/commit/127c11f4e3ee8c9059aa26b7d18cea7530d538ee))
* honour the Wasm design-server setting, dedupe the Wear probe, fail fast on HA readiness ([#944](https://github.com/yschimke/homeassistant-remotecompose/issues/944)) ([5d896d5](https://github.com/yschimke/homeassistant-remotecompose/commit/5d896d58e981b5c3ba9b5036b77c80bb1e4aa205))
* **ios:** limit plain HTTP to local networks and send homeassistant.toggle ([#948](https://github.com/yschimke/homeassistant-remotecompose/issues/948)) ([0ee47e3](https://github.com/yschimke/homeassistant-remotecompose/commit/0ee47e38eb7acd5b93e7f868716d38d911cc5a05))
* match Home Assistant's toggle domains, button options and thermostat unit ([#952](https://github.com/yschimke/homeassistant-remotecompose/issues/952)) ([d5628c7](https://github.com/yschimke/homeassistant-remotecompose/commit/d5628c7fd7835f189442ed99efda86d9dc9f690e))
* **rc-converter:** accept list and area targets, guard filter regexes, format numbers locale-free ([#936](https://github.com/yschimke/homeassistant-remotecompose/issues/936)) ([bc48937](https://github.com/yschimke/homeassistant-remotecompose/commit/bc489372347b934bd4e5b37bd882e0bfe9fc8c93))
* **rc-converter:** keep alarm panel, sensor sparkline and entity-filter cards live ([#951](https://github.com/yschimke/homeassistant-remotecompose/issues/951)) ([3f3c773](https://github.com/yschimke/homeassistant-remotecompose/commit/3f3c773367ac623d1506333c09cb951f682745fa))
* **rc-converter:** skip entities-card special rows instead of drawing toggle rows ([#947](https://github.com/yschimke/homeassistant-remotecompose/issues/947)) ([1673062](https://github.com/yschimke/homeassistant-remotecompose/commit/1673062606c2ea4d0377df1486e80f9f5087b8f7))
* **wear:** clear watch data on sign-out and keep sync freshness honest ([#953](https://github.com/yschimke/homeassistant-remotecompose/issues/953)) ([6cf3ebe](https://github.com/yschimke/homeassistant-remotecompose/commit/6cf3ebec7b5a87a3590aabc36eaf24e9f887477d))


### Performance Improvements

* **widgets:** send widget calls on the app's connected session ([#955](https://github.com/yschimke/homeassistant-remotecompose/issues/955)) ([20222e1](https://github.com/yschimke/homeassistant-remotecompose/commit/20222e1812f7de7db3a4052f3a2b386bacffbb12))

## [0.1.44](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.43...v0.1.44) (2026-10-18)


### Features

* add IKEA Showroom card design ([#912](https://github.com/yschimke/homeassistant-remotecompose/issues/912)) ([6b00df1](https://github.com/yschimke/homeassistant-remotecompose/commit/6b00df1dfaf5f46483b921e87e9e1e629365c535))
* add public bug report feedback flow ([#919](https://github.com/yschimke/homeassistant-remotecompose/issues/919)) ([71d69df](https://github.com/yschimke/homeassistant-remotecompose/commit/71d69df516e9ed74f2bccdd2188b3dc107bf34b2))
* add ten distinct Uber design families ([#913](https://github.com/yschimke/homeassistant-remotecompose/issues/913)) ([62b4646](https://github.com/yschimke/homeassistant-remotecompose/commit/62b4646ded17153f2b6c6ddc4daf3a269f151c16))
* **dashboard:** pack adaptive sections and add MeshCore chat ([#898](https://github.com/yschimke/homeassistant-remotecompose/issues/898)) ([4dd5d86](https://github.com/yschimke/homeassistant-remotecompose/commit/4dd5d86b694db1306d02a1e3aca5d4da9aacc845))
* **demo:** expose guarded native read-only HA dashboard ([#906](https://github.com/yschimke/homeassistant-remotecompose/issues/906)) ([8d0aa3f](https://github.com/yschimke/homeassistant-remotecompose/commit/8d0aa3fc14c1d10fdfcee33f03ab5f844d7ddf17))
* **design:** binding recipes so non-Kotlin hosts can play gauge templates ([#911](https://github.com/yschimke/homeassistant-remotecompose/issues/911)) ([e5b3c1f](https://github.com/yschimke/homeassistant-remotecompose/commit/e5b3c1fa74f5a5871d9f3eed251d28672d77eb10))
* **ha:** publish HACS packages and select dashboards ([#904](https://github.com/yschimke/homeassistant-remotecompose/issues/904)) ([9d4b78c](https://github.com/yschimke/homeassistant-remotecompose/commit/9d4b78c855733e4de7d625024d177941e760d538))
* script native demo Caddy route setup ([#924](https://github.com/yschimke/homeassistant-remotecompose/issues/924)) ([3cb5c0c](https://github.com/yschimke/homeassistant-remotecompose/commit/3cb5c0c9432bdb93b0ead883eefa2518d2369c95))


### Bug Fixes

* **android:** correct system bar contrast and inset layouts ([#923](https://github.com/yschimke/homeassistant-remotecompose/issues/923)) ([c50b6e6](https://github.com/yschimke/homeassistant-remotecompose/commit/c50b6e6a6541a8cbb0711dd0cb7fb1e725d03642))
* **android:** keep bottom fields and actions reachable with keyboard open ([#907](https://github.com/yschimke/homeassistant-remotecompose/issues/907)) ([524ca98](https://github.com/yschimke/homeassistant-remotecompose/commit/524ca98970ff89ab813e8f08c36a4c615b0c9bfc))
* consolidate launcher cards onto one resizable widget ([#921](https://github.com/yschimke/homeassistant-remotecompose/issues/921)) ([583ef82](https://github.com/yschimke/homeassistant-remotecompose/commit/583ef829b53f76d8b659a883c12cdd806fde3100))
* default launcher widgets to resizable 1x1 cells ([#915](https://github.com/yschimke/homeassistant-remotecompose/issues/915)) ([3e58106](https://github.com/yschimke/homeassistant-remotecompose/commit/3e581069301589f5facab838e93ed39564cd3042))
* embed pictures in direct launcher widget captures ([#917](https://github.com/yschimke/homeassistant-remotecompose/issues/917)) ([9b78b03](https://github.com/yschimke/homeassistant-remotecompose/commit/9b78b0388c0671d55335c63470e17bba51c0c452))
* keep short climate widgets readable and show media progress ([#918](https://github.com/yschimke/homeassistant-remotecompose/issues/918)) ([75bccf4](https://github.com/yschimke/homeassistant-remotecompose/commit/75bccf42207e00ea6712a9e7d367edd60f766d63))
* keep widget previews stable and installed data current ([#914](https://github.com/yschimke/homeassistant-remotecompose/issues/914)) ([44291e9](https://github.com/yschimke/homeassistant-remotecompose/commit/44291e9ae21916818d50aaa9c8ca1bbdadd8840c))
* restore iOS live updates and structured service calls ([#916](https://github.com/yschimke/homeassistant-remotecompose/issues/916)) ([d67dc37](https://github.com/yschimke/homeassistant-remotecompose/commit/d67dc3736d91d8a1670841131f06073553dc01b3))
* stabilize WASM dashboard cards and render HA images ([#925](https://github.com/yschimke/homeassistant-remotecompose/issues/925)) ([fcdd86e](https://github.com/yschimke/homeassistant-remotecompose/commit/fcdd86e3e5b71bc39a5438d065db3816737b9e83))
* update adaptive player documents on stable wrap slots ([#920](https://github.com/yschimke/homeassistant-remotecompose/issues/920)) ([e6423ed](https://github.com/yschimke/homeassistant-remotecompose/commit/e6423ed7152ac922f68631cdca169a1bdf8a7242))

## [0.1.43](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.42...v0.1.43) (2026-10-18)


### Features

* add public WASM demo and Home Assistant frontend integration ([#880](https://github.com/yschimke/homeassistant-remotecompose/issues/880)) ([c697441](https://github.com/yschimke/homeassistant-remotecompose/commit/c69744113679bf4e22b393890166e7b5cb19bc73))
* **cards:** a larger card type scale for phones ([#843](https://github.com/yschimke/homeassistant-remotecompose/issues/843)) ([47a8f38](https://github.com/yschimke/homeassistant-remotecompose/commit/47a8f38ee1da0db13ec69d3ee39ed23c835cc8dc))
* **cards:** Material Design Icons for card overrides and HA's domain defaults ([#845](https://github.com/yschimke/homeassistant-remotecompose/issues/845)) ([ef5ed18](https://github.com/yschimke/homeassistant-remotecompose/commit/ef5ed18a1ab16c545830ec138eae0c91e9e583c2))
* **cards:** tile card features, state_content, climate badge and color ([#855](https://github.com/yschimke/homeassistant-remotecompose/issues/855)) ([8b2e708](https://github.com/yschimke/homeassistant-remotecompose/commit/8b2e708b144a5c80c03a243d4e75d58f60cb5533))
* complete Console button hardware and add tape labels ([#895](https://github.com/yschimke/homeassistant-remotecompose/issues/895)) ([8c4e259](https://github.com/yschimke/homeassistant-remotecompose/commit/8c4e25940f551a445080cf471d27f714838d4c16))
* **dashboard:** lay out cards in each section on HA's 12-column grid ([#853](https://github.com/yschimke/homeassistant-remotecompose/issues/853)) ([c00d6ac](https://github.com/yschimke/homeassistant-remotecompose/commit/c00d6acd17073e0d713b80549b2207d6f9b74ae1))
* **dashboard:** sections lay out their cards by harc's designs, in HA's order ([#866](https://github.com/yschimke/homeassistant-remotecompose/issues/866)) ([43a6add](https://github.com/yschimke/homeassistant-remotecompose/commit/43a6add201b4a3733aafda440a1644adc8bc4387))
* **demo:** add isolated read-only Home Assistant backend ([#878](https://github.com/yschimke/homeassistant-remotecompose/issues/878)) ([f68c581](https://github.com/yschimke/homeassistant-remotecompose/commit/f68c5814d363fccbdd2faf8b69d3cd6a34372b0c))
* **deploy:** add repeatable demo HA host provisioning ([#889](https://github.com/yschimke/homeassistant-remotecompose/issues/889)) ([5addce2](https://github.com/yschimke/homeassistant-remotecompose/commit/5addce26a52b86dbd306fbc61c44db2e29104eb6))
* extend Console physical instruments and controls ([#894](https://github.com/yschimke/homeassistant-remotecompose/issues/894)) ([a147fff](https://github.com/yschimke/homeassistant-remotecompose/commit/a147fff45f3095bd85e1b1d72b25bcdb90ca8a40))
* give Console thermostats physical set-point controls ([#896](https://github.com/yschimke/homeassistant-remotecompose/issues/896)) ([94b77d7](https://github.com/yschimke/homeassistant-remotecompose/commit/94b77d70206230770d20bfbfbb1457db98a557be))
* **ha:** add authenticated WASM dashboard and Remote Compose cards ([#879](https://github.com/yschimke/homeassistant-remotecompose/issues/879)) ([9df9d98](https://github.com/yschimke/homeassistant-remotecompose/commit/9df9d9837720370ea2572ec12223957eacbd402e))
* **ha:** load Remote Compose card templates by URL ([#901](https://github.com/yschimke/homeassistant-remotecompose/issues/901)) ([6f27f38](https://github.com/yschimke/homeassistant-remotecompose/commit/6f27f387117cb82f10177e7903549024a309a5ee))
* **lovelace:** host dashboard editing, previews and reusable templates ([#834](https://github.com/yschimke/homeassistant-remotecompose/issues/834)) ([399fcb4](https://github.com/yschimke/homeassistant-remotecompose/commit/399fcb4dfddfa565aed36f283132be6250634db1))
* **lovelace:** publish dashboard catalog before host rollout ([#877](https://github.com/yschimke/homeassistant-remotecompose/issues/877)) ([cd6731a](https://github.com/yschimke/homeassistant-remotecompose/commit/cd6731a2fdf2ca3c6e5f32d3729e27fa2ae65b6e))
* **mobile:** add placeholder cards and agent handoff ([#900](https://github.com/yschimke/homeassistant-remotecompose/issues/900)) ([80c26a3](https://github.com/yschimke/homeassistant-remotecompose/commit/80c26a3ee05381596b943da07333c282f88484e5))
* **themes:** every card shows an unavailable entity the way its uber theme does ([#881](https://github.com/yschimke/homeassistant-remotecompose/issues/881)) ([f09d584](https://github.com/yschimke/homeassistant-remotecompose/commit/f09d584ae3a39a2a37bee5cb52513ea10eb09755))


### Bug Fixes

* **a11y:** read an entity's name once; entity rows are 48dp touch targets ([#871](https://github.com/yschimke/homeassistant-remotecompose/issues/871)) ([9d92f4d](https://github.com/yschimke/homeassistant-remotecompose/commit/9d92f4d4b8b16393865dfff94be16c0a83d7bf62))
* **app:** keep the dashboard title on one line ([#837](https://github.com/yschimke/homeassistant-remotecompose/issues/837)) ([4270ce5](https://github.com/yschimke/homeassistant-remotecompose/commit/4270ce5d46314da96483e38cb8e169b0ffeafe33))
* **cards:** a clear idle state for the Bambu print card ([#838](https://github.com/yschimke/homeassistant-remotecompose/issues/838)) ([483ef3e](https://github.com/yschimke/homeassistant-remotecompose/commit/483ef3e77fded9e4dc95ba5409eee8e5ad6abf67))
* **cards:** a history graph with no history fits the Wear small slot ([#852](https://github.com/yschimke/homeassistant-remotecompose/issues/852)) ([6bbdd9c](https://github.com/yschimke/homeassistant-remotecompose/commit/6bbdd9c5b0a7c61806fcd9c794d417c19d946a60))
* **cards:** bake the entities rows' on/off state into widget templates ([#863](https://github.com/yschimke/homeassistant-remotecompose/issues/863)) ([a016cc0](https://github.com/yschimke/homeassistant-remotecompose/commit/a016cc0a97f647a477ed9e2275e74a2e630e0abe))
* **cards:** Bambu cards act on the configured printer, never a guessed one ([#844](https://github.com/yschimke/homeassistant-remotecompose/issues/844)) ([f9f1977](https://github.com/yschimke/homeassistant-remotecompose/commit/f9f1977da35dba6f4e8dc96fee39ee85fadfbc9e))
* **cards:** climate tile badge and mode buttons draw HA's MDI glyphs ([#867](https://github.com/yschimke/homeassistant-remotecompose/issues/867)) ([43ccb52](https://github.com/yschimke/homeassistant-remotecompose/commit/43ccb520be815ba679dd34d52dca6efee671795c))
* **cards:** fit the larger type into the Wear small slot and fixed widget cells ([#848](https://github.com/yschimke/homeassistant-remotecompose/issues/848)) ([27749ff](https://github.com/yschimke/homeassistant-remotecompose/commit/27749fff4c7654f802b4d3a1fe8cf1e06d9144e2))
* **cards:** garage door controls follow the door, and the door looks like a door ([#851](https://github.com/yschimke/homeassistant-remotecompose/issues/851)) ([53c4110](https://github.com/yschimke/homeassistant-remotecompose/commit/53c4110bde8ab1249a60a28927d5b82b971c3823))
* **cards:** give every tappable card part a 48dp touch target ([#890](https://github.com/yschimke/homeassistant-remotecompose/issues/890)) ([35374ea](https://github.com/yschimke/homeassistant-remotecompose/commit/35374ea015387a07ae5bf4a717a86be2c994a5ab))
* **cards:** give the entities card row lists that grow with the widget ([#861](https://github.com/yschimke/homeassistant-remotecompose/issues/861)) ([55ca5a9](https://github.com/yschimke/homeassistant-remotecompose/commit/55ca5a9d944d2b4ef1c3f1ce681632129ad0722c))
* **cards:** history graphs use configured names, readable windows and one empty state ([#849](https://github.com/yschimke/homeassistant-remotecompose/issues/849)) ([4b4d3f2](https://github.com/yschimke/homeassistant-remotecompose/commit/4b4d3f208162a1334fd1cb64621b64935dae7350))
* **cards:** humanise the sensor card's graph window label ([#858](https://github.com/yschimke/homeassistant-remotecompose/issues/858)) ([dca4b72](https://github.com/yschimke/homeassistant-remotecompose/commit/dca4b72fe26eb5b738d0644acd30121452334105))
* **cards:** keep neighbouring touch targets from overlapping ([#892](https://github.com/yschimke/homeassistant-remotecompose/issues/892)) ([f813ade](https://github.com/yschimke/homeassistant-remotecompose/commit/f813ade6bf7f830a3d7e00c530f588fa23662563))
* **cards:** keep the Bambu fallback state on one line on Wear ([#856](https://github.com/yschimke/homeassistant-remotecompose/issues/856)) ([5d5fc85](https://github.com/yschimke/homeassistant-remotecompose/commit/5d5fc8526f1587e40e8a749440d16cbde7e04da5))
* **cards:** lay grid cards out in columns that wrap, and honour aspect_ratio ([#841](https://github.com/yschimke/homeassistant-remotecompose/issues/841)) ([ae3d61b](https://github.com/yschimke/homeassistant-remotecompose/commit/ae3d61b5964a2d15eece55b3e54f1777bad105dd))
* **cards:** nested cards in a launcher widget lay out for their own share ([#868](https://github.com/yschimke/homeassistant-remotecompose/issues/868)) ([c76482b](https://github.com/yschimke/homeassistant-remotecompose/commit/c76482bbc8b46d57d6f7c8230cefa52867c3d403))
* **cards:** read the clock card's template bindings from the injected clock ([#857](https://github.com/yschimke/homeassistant-remotecompose/issues/857)) ([8914123](https://github.com/yschimke/homeassistant-remotecompose/commit/8914123977d1bd18981c39a4b65af9e88a6c6136))
* **cards:** reflow the map card's rows and fit the weather chips ([#854](https://github.com/yschimke/homeassistant-remotecompose/issues/854)) ([9b524cc](https://github.com/yschimke/homeassistant-remotecompose/commit/9b524cc6a4c2e7fa929a76e0a1e32faf032ec3fa))
* **cards:** show an AMS tray's unknown remaining filament as "—", not "-1 %" ([#865](https://github.com/yschimke/homeassistant-remotecompose/issues/865)) ([a20cac6](https://github.com/yschimke/homeassistant-remotecompose/commit/a20cac6960f6606d257ecdd34f3d32a3f8b76082))
* **cards:** state colour follows state, and unavailable entities look unavailable ([#846](https://github.com/yschimke/homeassistant-remotecompose/issues/846)) ([ad2a7b7](https://github.com/yschimke/homeassistant-remotecompose/commit/ad2a7b7dc5bf727adb6cf1f0c49bbc33d7b42806))
* **dashboard:** sections views honour header, column_span and balanced columns ([#850](https://github.com/yschimke/homeassistant-remotecompose/issues/850)) ([2909a53](https://github.com/yschimke/homeassistant-remotecompose/commit/2909a5316b834200e73b2a4472da09e6849e4f70))
* **demo:** show stand-in pictures for demo cameras and images ([#839](https://github.com/yschimke/homeassistant-remotecompose/issues/839)) ([c20ae6f](https://github.com/yschimke/homeassistant-remotecompose/commit/c20ae6fd64a7756ab814106fe2db3c9781820ea2))
* **demo:** tidy demo dashboard data flagged by the usability audit ([#860](https://github.com/yschimke/homeassistant-remotecompose/issues/860)) ([9ee2e7e](https://github.com/yschimke/homeassistant-remotecompose/commit/9ee2e7eaaa526c2a9a3b26e9fa1bd1f070ddf0d7))
* **demo:** verify HA facade through its isolated edge network ([#886](https://github.com/yschimke/homeassistant-remotecompose/issues/886)) ([31e5d07](https://github.com/yschimke/homeassistant-remotecompose/commit/31e5d0793204a39835c03a190fa8665402fe0796))
* **deps:** update compose-ai-tools ([#826](https://github.com/yschimke/homeassistant-remotecompose/issues/826)) ([6026b67](https://github.com/yschimke/homeassistant-remotecompose/commit/6026b677615980f41653291b654943ea6ed57cac))
* **deps:** update dependency org.jetbrains:markdown to v0.7.18 ([#825](https://github.com/yschimke/homeassistant-remotecompose/issues/825)) ([867a2f1](https://github.com/yschimke/homeassistant-remotecompose/commit/867a2f102821ed3fed03c26aa9e3eafa40c41a70))
* **designs:** explain unsupported theme mode filters ([#876](https://github.com/yschimke/homeassistant-remotecompose/issues/876)) ([2557c61](https://github.com/yschimke/homeassistant-remotecompose/commit/2557c616f7443bf7069d381374853edcce420a81))
* **designs:** make console available in both modes ([#888](https://github.com/yschimke/homeassistant-remotecompose/issues/888)) ([2eb8cf0](https://github.com/yschimke/homeassistant-remotecompose/commit/2eb8cf016d32cb5a6dd811f9e97cb40d1fcd69bf))
* **entities:** sensors read their state; an unavailable switch reads Unavailable ([#869](https://github.com/yschimke/homeassistant-remotecompose/issues/869)) ([8c19e01](https://github.com/yschimke/homeassistant-remotecompose/commit/8c19e0140c5e07cd86bad002507d073a05788448))
* **grid:** a short last row stretches; picture grids keep HA's columns ([#875](https://github.com/yschimke/homeassistant-remotecompose/issues/875)) ([42dbdee](https://github.com/yschimke/homeassistant-remotecompose/commit/42dbdee650d15365f40282512f405856ef5e5a36))
* **grid:** hidden conditionals take no cell; a shown one sizes as its card ([#874](https://github.com/yschimke/homeassistant-remotecompose/issues/874)) ([13f2323](https://github.com/yschimke/homeassistant-remotecompose/commit/13f2323388c0a7b78536d884975ef204d7884408))
* **ha:** validate live card bindings and fill panel height ([#887](https://github.com/yschimke/homeassistant-remotecompose/issues/887)) ([b1e8693](https://github.com/yschimke/homeassistant-remotecompose/commit/b1e869324acc2ee00cc9483af3c2da03608d6487))
* **markdown:** linked badges are named 48dp buttons ([#870](https://github.com/yschimke/homeassistant-remotecompose/issues/870)) ([b6c2812](https://github.com/yschimke/homeassistant-remotecompose/commit/b6c28125a54345c2273f53ae26e5aac87b2ac442))
* **markdown:** render bold and inline code like HA's markdown card ([#859](https://github.com/yschimke/homeassistant-remotecompose/issues/859)) ([5ea8c24](https://github.com/yschimke/homeassistant-remotecompose/commit/5ea8c2490fb45e0c08b8dd7931fd23115fa868bd))
* **model:** format states like Home Assistant does, and never invent a value ([#847](https://github.com/yschimke/homeassistant-remotecompose/issues/847)) ([9949187](https://github.com/yschimke/homeassistant-remotecompose/commit/994918782f2cc80f781777c1637fa77e988f87d7))
* **previews:** dashboard images are drawn before the capture, every run ([#873](https://github.com/yschimke/homeassistant-remotecompose/issues/873)) ([21fe33b](https://github.com/yschimke/homeassistant-remotecompose/commit/21fe33b45b4eae959ddb2bdb5d825fddee7ede9b))
* **previews:** label the launcher-widget player with its card's name ([#893](https://github.com/yschimke/homeassistant-remotecompose/issues/893)) ([53e31ae](https://github.com/yschimke/homeassistant-remotecompose/commit/53e31ae45dd9143eb59db6ce118b9b0ebe30d7e6))
* **release:** make Apple asset checksums portable ([#899](https://github.com/yschimke/homeassistant-remotecompose/issues/899)) ([7e64a2c](https://github.com/yschimke/homeassistant-remotecompose/commit/7e64a2ce7aa18ba7c90b4c358c7900fce0771819))
* **sections:** leave hidden conditionals out of section rows ([#882](https://github.com/yschimke/homeassistant-remotecompose/issues/882)) ([d0ef1fc](https://github.com/yschimke/homeassistant-remotecompose/commit/d0ef1fcc10ca5de2d44bdd3446c49298e39ba81a))
* **ui:** collapse demo controls into one toolbar ([#897](https://github.com/yschimke/homeassistant-remotecompose/issues/897)) ([13f80b1](https://github.com/yschimke/homeassistant-remotecompose/commit/13f80b1a8ceedba54120365d3e2b38c6eef14228))
* **wear:** a Bambu spool's colour and remaining filament reach the watch ([#872](https://github.com/yschimke/homeassistant-remotecompose/issues/872)) ([39a5505](https://github.com/yschimke/homeassistant-remotecompose/commit/39a5505551eb8612980cf93c1ef1dddc33d1a8ff))
* **wear:** sync card styles and improve widget quality ([#836](https://github.com/yschimke/homeassistant-remotecompose/issues/836)) ([5d64f1f](https://github.com/yschimke/homeassistant-remotecompose/commit/5d64f1f50ce37f58cc2c929e7e70312caa6b47d2))

## [0.1.42](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.41...v0.1.42) (2026-10-16)


### Features

* card designs made for one kind of device ([#830](https://github.com/yschimke/homeassistant-remotecompose/issues/830)) ([4459268](https://github.com/yschimke/homeassistant-remotecompose/commit/4459268b0051be0197e94f9c1bbcc4d8356b309c))
* card style overrides, agent-edited dashboards, and published user designs ([#829](https://github.com/yschimke/homeassistant-remotecompose/issues/829)) ([539edb9](https://github.com/yschimke/homeassistant-remotecompose/commit/539edb9b7e886be2f0388de56fe821c40cce9b99))
* **design-server:** editable .uid source for every library design ([#831](https://github.com/yschimke/homeassistant-remotecompose/issues/831)) ([d73fcda](https://github.com/yschimke/homeassistant-remotecompose/commit/d73fcda1a0c297d28af9daa6710edab937a1653e))
* **embed:** ha-card finds its own design when given only a card ([#833](https://github.com/yschimke/homeassistant-remotecompose/issues/833)) ([0550815](https://github.com/yschimke/homeassistant-remotecompose/commit/0550815a6bf1b11902551da3817fda75be160b75))
* **ha-cards:** preview every card on Wear, the launcher and app widths ([#835](https://github.com/yschimke/homeassistant-remotecompose/issues/835)) ([540a8b8](https://github.com/yschimke/homeassistant-remotecompose/commit/540a8b8c5b8102f6f2301cf50a8d4b352995bc3f))
* **rc-converter:** render unsupported custom cards as their entities ([#827](https://github.com/yschimke/homeassistant-remotecompose/issues/827)) ([0949347](https://github.com/yschimke/homeassistant-remotecompose/commit/09493477311c2a8824a3fceb50789bbcfa7a6ffa))
* resolve any card to its library design; launcher widgets take the card style ([#832](https://github.com/yschimke/homeassistant-remotecompose/issues/832)) ([007c52d](https://github.com/yschimke/homeassistant-remotecompose/commit/007c52d58d970c50761a2e37061ed7f5d94e05f6))

## [0.1.41](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.40...v0.1.41) (2026-10-15)


### Features

* **app:** fetch card designs by style, variant and author, on by default ([#822](https://github.com/yschimke/homeassistant-remotecompose/issues/822)) ([639dcd8](https://github.com/yschimke/homeassistant-remotecompose/commit/639dcd873f3578c9c4e220b7cb9e454bd16ed3eb))
* **app:** keep the app's own card designs on disk, and show what the server lacks ([#824](https://github.com/yschimke/homeassistant-remotecompose/issues/824)) ([d4885a4](https://github.com/yschimke/homeassistant-remotecompose/commit/d4885a4f94facdd558ff03f268e7ae79b2dad30d))
* **ha-cards:** capture stickers in named WearM3 colours and declare the app's themes ([#821](https://github.com/yschimke/homeassistant-remotecompose/issues/821)) ([f223e36](https://github.com/yschimke/homeassistant-remotecompose/commit/f223e36f79a6634b87e36a41056a32366a47a9df))

## [0.1.40](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.39...v0.1.40) (2026-10-15)


### Features

* **design-server:** tag designs by card type, style, variant and author ([#819](https://github.com/yschimke/homeassistant-remotecompose/issues/819)) ([ce37e4a](https://github.com/yschimke/homeassistant-remotecompose/commit/ce37e4a42daed4cbd0ac0b6261c1cf7bbc9de357))


### Bug Fixes

* **deps:** update compose-ai-tools ([#811](https://github.com/yschimke/homeassistant-remotecompose/issues/811)) ([cfbad96](https://github.com/yschimke/homeassistant-remotecompose/commit/cfbad962d2d6919134519b8696ee2df89c735a11))
* restore platform widget rendering and Card Studio previews ([#818](https://github.com/yschimke/homeassistant-remotecompose/issues/818)) ([7490ef1](https://github.com/yschimke/homeassistant-remotecompose/commit/7490ef121368a727e32f46da13bcaa12918616a0))

## [0.1.39](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.38...v0.1.39) (2026-10-14)


### Features

* add card studio and agent drafts to mobile and desktop ([#784](https://github.com/yschimke/homeassistant-remotecompose/issues/784)) ([1e05074](https://github.com/yschimke/homeassistant-remotecompose/commit/1e05074cfa55735b16890f4dabcdcf16928371c6))
* **app:** long-press a dashboard card to fork it into the card designer ([#810](https://github.com/yschimke/homeassistant-remotecompose/issues/810)) ([e085138](https://github.com/yschimke/homeassistant-remotecompose/commit/e08513899cb94ed6997790cf7d07487b4636a644))
* bundle UI Builder in the design server and seed card designs from schemas ([#769](https://github.com/yschimke/homeassistant-remotecompose/issues/769)) ([ded16db](https://github.com/yschimke/homeassistant-remotecompose/commit/ded16dbe9fb5874d4e4fda09832facff4f397b55))
* card component system — theming rules, data hierarchy, adaptive measurements, uber themes ([#792](https://github.com/yschimke/homeassistant-remotecompose/issues/792)) ([dee6244](https://github.com/yschimke/homeassistant-remotecompose/commit/dee62441c1a309655fa2e89adfecc5d210c2c425))
* card design server spike, off unless a server URL is configured ([#741](https://github.com/yschimke/homeassistant-remotecompose/issues/741)) ([bd2b86a](https://github.com/yschimke/homeassistant-remotecompose/commit/bd2b86a116f5a51ec23c3665a8a1726f34bad544))
* card design server with a template browser ([#768](https://github.com/yschimke/homeassistant-remotecompose/issues/768)) ([6012b7c](https://github.com/yschimke/homeassistant-remotecompose/commit/6012b7cb3480f0109c37a63d36e36529d9b77220))
* card styles theme the control dials, graphs, controls, Wear and TV ([#813](https://github.com/yschimke/homeassistant-remotecompose/issues/813)) ([185a97a](https://github.com/yschimke/homeassistant-remotecompose/commit/185a97a9d0121759a5d13ae830d907b30425d01a))
* Console skeuomorphic uber theme, with haptics and synthesized interface sounds ([#800](https://github.com/yschimke/homeassistant-remotecompose/issues/800)) ([acd2d6e](https://github.com/yschimke/homeassistant-remotecompose/commit/acd2d6eec2c1994b90ba29533b82b129c1c454d6))
* design Home Assistant key surfaces with adaptive UID references ([#721](https://github.com/yschimke/homeassistant-remotecompose/issues/721)) ([2fa9d9a](https://github.com/yschimke/homeassistant-remotecompose/commit/2fa9d9aca6fb039084be7fec4988e1ce0e90c9e0))
* **design-server:** link the card designer and catalog as paths on ha.coo.ee ([#809](https://github.com/yschimke/homeassistant-remotecompose/issues/809)) ([d3ccc6d](https://github.com/yschimke/homeassistant-remotecompose/commit/d3ccc6de6beae0f631e3799ee4dcb5f06a6d7364))
* **design-server:** make ha.coo.ee's front page about the app, with a look at the card designer ([#804](https://github.com/yschimke/homeassistant-remotecompose/issues/804)) ([06c7302](https://github.com/yschimke/homeassistant-remotecompose/commit/06c7302f3410431f284b596cc4ef1936a21c7c17))
* **design-server:** publish the image to GHCR from main ([#815](https://github.com/yschimke/homeassistant-remotecompose/issues/815)) ([96c1188](https://github.com/yschimke/homeassistant-remotecompose/commit/96c11885bb8ff98493ad8e4adc2f213e0f4c86fe))
* embed a Home Assistant card in any web page ([#778](https://github.com/yschimke/homeassistant-remotecompose/issues/778)) ([9d31686](https://github.com/yschimke/homeassistant-remotecompose/commit/9d31686c438728895865db69012c7a310ff1adb7))
* GitHub sign-in for the design server, each seeded design shared with its designer ([#773](https://github.com/yschimke/homeassistant-remotecompose/issues/773)) ([bc0fc5e](https://github.com/yschimke/homeassistant-remotecompose/commit/bc0fc5ea5821d116a3fc8622ca79557fa6c31563))
* ha-cards UI-builder catalog for dashboard cards, Wear widgets and launcher widgets ([#781](https://github.com/yschimke/homeassistant-remotecompose/issues/781)) ([c01db26](https://github.com/yschimke/homeassistant-remotecompose/commit/c01db26b98b0bbb901b4531f2c83f15962cba62f))
* **ha-cards-catalog:** start designs as a dashboard section, a card or a component ([#803](https://github.com/yschimke/homeassistant-remotecompose/issues/803)) ([b311764](https://github.com/yschimke/homeassistant-remotecompose/commit/b3117644aac760c43bb5e947bc9c7d9f78dc843e))
* list and object components in the typed catalog ([#751](https://github.com/yschimke/homeassistant-remotecompose/issues/751)) ([6668c7a](https://github.com/yschimke/homeassistant-remotecompose/commit/6668c7a03d5b9f1c4df381c1dab1484219ed588e))
* play cards and previews with the CMP Remote Compose player ([#731](https://github.com/yschimke/homeassistant-remotecompose/issues/731)) ([dc167af](https://github.com/yschimke/homeassistant-remotecompose/commit/dc167af5347c3622a0c3dd463aa3485a09ecff5c))
* prepare and preview adaptive home screen widgets ([#798](https://github.com/yschimke/homeassistant-remotecompose/issues/798)) ([26943a4](https://github.com/yschimke/homeassistant-remotecompose/commit/26943a44af0c54853169d4f1f42c05b4536a6d5d))
* publish and consume the initial Android component catalog ([#717](https://github.com/yschimke/homeassistant-remotecompose/issues/717)) ([59b3a77](https://github.com/yschimke/homeassistant-remotecompose/commit/59b3a77a3003c9098ba5a13da9d62d090729b1d6))
* **rc-components-ui:** plain-data wrappers for every card ([#774](https://github.com/yschimke/homeassistant-remotecompose/issues/774)) ([0d7bba7](https://github.com/yschimke/homeassistant-remotecompose/commit/0d7bba77cc05252effff5e75973c091bef908c83))
* real cards in the TV kiosk, and legible accents under card styles ([#816](https://github.com/yschimke/homeassistant-remotecompose/issues/816)) ([3102ab0](https://github.com/yschimke/homeassistant-remotecompose/commit/3102ab090420c7c95af3667881139a81bb00e929))
* render alarm panel cards from designs ([#753](https://github.com/yschimke/homeassistant-remotecompose/issues/753)) ([4aa4348](https://github.com/yschimke/homeassistant-remotecompose/commit/4aa434803ffc9f992fbb515719e89f2c6e1705a9))
* render entity, button, heading, glance and entities cards from designs ([#752](https://github.com/yschimke/homeassistant-remotecompose/issues/752)) ([a01ddf9](https://github.com/yschimke/homeassistant-remotecompose/commit/a01ddf97b7795a2a15255592ef0472e50b152990))
* render every card from designs, and bake launcher and Wear widgets with rc-player-edit ([#760](https://github.com/yschimke/homeassistant-remotecompose/issues/760)) ([6419ad4](https://github.com/yschimke/homeassistant-remotecompose/commit/6419ad4e1b556690c59112d95cb77c2409db992e))
* render gauge, clock and placeholder cards from designs ([#759](https://github.com/yschimke/homeassistant-remotecompose/issues/759)) ([1afb4cf](https://github.com/yschimke/homeassistant-remotecompose/commit/1afb4cf3c2c7a6f3adecf1db57b47d8ea9b0c323))
* render templatable cards from designs, server first with a local library fallback ([#748](https://github.com/yschimke/homeassistant-remotecompose/issues/748)) ([a99eb88](https://github.com/yschimke/homeassistant-remotecompose/commit/a99eb8866fd5a1f096fbb798d82101c4abffbca8))
* sync entity pictures to the watch and bake them into Wear widgets ([#763](https://github.com/yschimke/homeassistant-remotecompose/issues/763)) ([54b56d1](https://github.com/yschimke/homeassistant-remotecompose/commit/54b56d1eb709f972c0865c90fd81c307c03080a2))
* thermostat dial and a Console example in the ha-cards builder ([#806](https://github.com/yschimke/homeassistant-remotecompose/issues/806)) ([124b8e6](https://github.com/yschimke/homeassistant-remotecompose/commit/124b8e66b1e5f18b2deec0287f611e2cbe755d1c))
* uber themes as real designs, and a Card style picker in Settings ([#797](https://github.com/yschimke/homeassistant-remotecompose/issues/797)) ([b2ecd3d](https://github.com/yschimke/homeassistant-remotecompose/commit/b2ecd3db751fa5733eff1c8ecc35cb29762a2208))
* **ui-builder-catalog:** add editable Home Assistant card parts ([#783](https://github.com/yschimke/homeassistant-remotecompose/issues/783)) ([c3f4eb4](https://github.com/yschimke/homeassistant-remotecompose/commit/c3f4eb4e6f621cc3eee200bf3cac79df065b4534))
* **ui-builder:** publish the complete typed native card catalog ([#785](https://github.com/yschimke/homeassistant-remotecompose/issues/785)) ([a51340a](https://github.com/yschimke/homeassistant-remotecompose/commit/a51340a9309c1fc2f47663d6ba3002d9480bdf78))
* widen the typed catalog with tile, button, entity row and horizontal stack ([#732](https://github.com/yschimke/homeassistant-remotecompose/issues/732)) ([c73fb5d](https://github.com/yschimke/homeassistant-remotecompose/commit/c73fb5d933524d368ba94a3bbf14518f70ad2ef3))


### Bug Fixes

* **deps:** update androidx-wear to v1.7.1 ([#757](https://github.com/yschimke/homeassistant-remotecompose/issues/757)) ([13f267d](https://github.com/yschimke/homeassistant-remotecompose/commit/13f267df40356acf426afc45d4d22e834f031c36))
* **deps:** update compose-ai-tools ([#735](https://github.com/yschimke/homeassistant-remotecompose/issues/735)) ([b493036](https://github.com/yschimke/homeassistant-remotecompose/commit/b493036e366246814f59a1490e0225b3badd4899))
* **deps:** update compose-ai-tools ([#744](https://github.com/yschimke/homeassistant-remotecompose/issues/744)) ([1f95279](https://github.com/yschimke/homeassistant-remotecompose/commit/1f95279b9bb665291d8f51c084176c329893c754))
* **deps:** update compose-ai-tools ([#767](https://github.com/yschimke/homeassistant-remotecompose/issues/767)) ([49a0569](https://github.com/yschimke/homeassistant-remotecompose/commit/49a0569ff2e9c1efd1531638aabde88e1c7c8c1e))
* **deps:** update compose-ai-tools ([#775](https://github.com/yschimke/homeassistant-remotecompose/issues/775)) ([277c6d9](https://github.com/yschimke/homeassistant-remotecompose/commit/277c6d9cabceff6f01093ec012accac1a0be5915))
* **deps:** update compose-ai-tools ([#779](https://github.com/yschimke/homeassistant-remotecompose/issues/779)) ([cbd7544](https://github.com/yschimke/homeassistant-remotecompose/commit/cbd75444f5a444956efe86bafc99ed4bc5741330))
* **deps:** update compose-ai-tools ([#790](https://github.com/yschimke/homeassistant-remotecompose/issues/790)) ([1d28bf5](https://github.com/yschimke/homeassistant-remotecompose/commit/1d28bf52af9626e72954ed2d0993ec50dbe34a88))
* **deps:** update compose-ai-tools ([#799](https://github.com/yschimke/homeassistant-remotecompose/issues/799)) ([ace0fa0](https://github.com/yschimke/homeassistant-remotecompose/commit/ace0fa069d21ef99ea18ca3a160c0bb26dc409ec))
* **deps:** update dependency androidx.compose.material3:material3 to v1.5.0-beta01 ([#758](https://github.com/yschimke/homeassistant-remotecompose/issues/758)) ([e3b2443](https://github.com/yschimke/homeassistant-remotecompose/commit/e3b24432e430fe0b77fd1660fb22dddbb805b345))
* **deps:** update dependency ee.schimke.composeai:compose-preview-ui-builder-runtime to v3.114.0 ([#807](https://github.com/yschimke/homeassistant-remotecompose/issues/807)) ([c3ed0ca](https://github.com/yschimke/homeassistant-remotecompose/commit/c3ed0ca065a8fd96075d44b69afa42c8f80a86f2))
* **deps:** update dependency ee.schimke.composeai:data-render-core to v3.28.0 ([#726](https://github.com/yschimke/homeassistant-remotecompose/issues/726)) ([be56937](https://github.com/yschimke/homeassistant-remotecompose/commit/be5693740d4a8df584f03d85a9bbbb72bae35897))
* **deps:** update dependency ee.schimke.composeai:data-render-core to v3.31.0 ([#793](https://github.com/yschimke/homeassistant-remotecompose/issues/793)) ([f08377d](https://github.com/yschimke/homeassistant-remotecompose/commit/f08377d232785ded568740338e3cb66ddd9fdd3c))
* **deps:** update dependency ee.schimke.composeai:data-render-core to v3.32.0 ([#802](https://github.com/yschimke/homeassistant-remotecompose/issues/802)) ([92f0c96](https://github.com/yschimke/homeassistant-remotecompose/commit/92f0c96caa9d599c32ff91d67d105f1a4a506443))
* **deps:** update dependency ee.schimke.composeai:rc-player-compose to v2.10.0 ([#776](https://github.com/yschimke/homeassistant-remotecompose/issues/776)) ([1fbe4f4](https://github.com/yschimke/homeassistant-remotecompose/commit/1fbe4f491d207daebdddfe20c04a525d0e295c0b))
* **deps:** update dependency ee.schimke.composeai:rc-player-compose to v2.5.0 ([#724](https://github.com/yschimke/homeassistant-remotecompose/issues/724)) ([408d1df](https://github.com/yschimke/homeassistant-remotecompose/commit/408d1df4f91fc7b2176438da0297a60ca9325dda))
* **deps:** update dependency org.jetbrains:markdown to v0.7.17 ([#788](https://github.com/yschimke/homeassistant-remotecompose/issues/788)) ([7bee3e2](https://github.com/yschimke/homeassistant-remotecompose/commit/7bee3e233f5128e5861c43ffbf069ead59772b84))
* design server keeps the previous manifest until new blobs arrive, re-checks periodically ([#745](https://github.com/yschimke/homeassistant-remotecompose/issues/745)) ([adc29b9](https://github.com/yschimke/homeassistant-remotecompose/commit/adc29b93fa050cf911044a57fc12d157a40c7384))
* design server review findings — atomic library, card-specific schema bindings, unsupported bindings, UI_BUILDER_HOST ([#772](https://github.com/yschimke/homeassistant-remotecompose/issues/772)) ([3e377fc](https://github.com/yschimke/homeassistant-remotecompose/commit/3e377fc0f4271f74f9424bb6a441b54355c6b2e6))
* **design-server:** carry a gauge's unit into the ha-cards templates ([#782](https://github.com/yschimke/homeassistant-remotecompose/issues/782)) ([52ed43a](https://github.com/yschimke/homeassistant-remotecompose/commit/52ed43ae5dc538ff09dd88bd8c160fc23427edb1))
* install libGL and fontconfig in the design server image ([#770](https://github.com/yschimke/homeassistant-remotecompose/issues/770)) ([a0ac9c4](https://github.com/yschimke/homeassistant-remotecompose/commit/a0ac9c4bb8b7c29de6556dfaaeac8226c37bffc1))
* keep offline Robolectric SDK images aligned with API 35 tests ([#762](https://github.com/yschimke/homeassistant-remotecompose/issues/762)) ([822d282](https://github.com/yschimke/homeassistant-remotecompose/commit/822d282e61aa9785c2461b369fddcd4e30a81e0b))
* keep Wear widgets current while the watch app is closed ([#765](https://github.com/yschimke/homeassistant-remotecompose/issues/765)) ([7bb9787](https://github.com/yschimke/homeassistant-remotecompose/commit/7bb97871d97dda3ed2c9f7383682c9a65459ce24))
* make Card Studio browser handoffs work with published catalogs ([#787](https://github.com/yschimke/homeassistant-remotecompose/issues/787)) ([9d7dbbd](https://github.com/yschimke/homeassistant-remotecompose/commit/9d7dbbd916725a26688c84173813ca9f02869cf5))
* match in-app widget previews to launcher rendering ([#801](https://github.com/yschimke/homeassistant-remotecompose/issues/801)) ([a2d7800](https://github.com/yschimke/homeassistant-remotecompose/commit/a2d7800432da1330c688682899462983949b1bf5))
* pin desktop build checkouts to immutable commits ([#718](https://github.com/yschimke/homeassistant-remotecompose/issues/718)) ([1a9e0f3](https://github.com/yschimke/homeassistant-remotecompose/commit/1a9e0f37273b5d59f0c4bc8b1e2239b31fe568d9))
* polish widget sizing and Card Studio feedback ([#812](https://github.com/yschimke/homeassistant-remotecompose/issues/812)) ([80be155](https://github.com/yschimke/homeassistant-remotecompose/commit/80be1553dc8d47fd721065506b2ca1aa75cf1e52))
* push is_on from the same active state converters bake ([#733](https://github.com/yschimke/homeassistant-remotecompose/issues/733)) ([c848c68](https://github.com/yschimke/homeassistant-remotecompose/commit/c848c68501393b88765d8bbf532968b6ed635ddf))
* render Card Studio content with the served catalog ([#791](https://github.com/yschimke/homeassistant-remotecompose/issues/791)) ([31c1524](https://github.com/yschimke/homeassistant-remotecompose/commit/31c15241dd90688396bfd3208c6bedc3ffccb694))
* restore the typed component catalog workflow on main ([#737](https://github.com/yschimke/homeassistant-remotecompose/issues/737)) ([7f8327e](https://github.com/yschimke/homeassistant-remotecompose/commit/7f8327eee3c53be9bb8102435bb5e972a6d1a4eb))
* sync card designs nightly while charging instead of polling from the dashboard ([#746](https://github.com/yschimke/homeassistant-remotecompose/issues/746)) ([1b99b77](https://github.com/yschimke/homeassistant-remotecompose/commit/1b99b7729482e1d8d407ff78916627debe394488))
* **ui-builder-catalog:** correct live metric and release metadata ([#786](https://github.com/yschimke/homeassistant-remotecompose/issues/786)) ([d32323b](https://github.com/yschimke/homeassistant-remotecompose/commit/d32323bf379c2b2958cdcc62c963d01afab4272f))
* use the same is_on rule in area, picture and entity-filter cards ([#734](https://github.com/yschimke/homeassistant-remotecompose/issues/734)) ([7aab0a3](https://github.com/yschimke/homeassistant-remotecompose/commit/7aab0a3a0eb45931d742ec09bca5ec7e5d068f31))
* wait for Compose focus before browser login input ([#720](https://github.com/yschimke/homeassistant-remotecompose/issues/720)) ([80aaeba](https://github.com/yschimke/homeassistant-remotecompose/commit/80aaeba4e9925de0a65d60a6e9142b86f9109480))

## [0.1.38](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.37...v0.1.38) (2026-10-10)


### Features

* add adaptive dashboard browser UID pilot ([#700](https://github.com/yschimke/homeassistant-remotecompose/issues/700)) ([5ea0ba7](https://github.com/yschimke/homeassistant-remotecompose/commit/5ea0ba7e8fe812d23667ff7aef50b1b4ee22f5b6))
* add adaptive dashboard UID references to the existing catalog ([#704](https://github.com/yschimke/homeassistant-remotecompose/issues/704)) ([b7ff51e](https://github.com/yschimke/homeassistant-remotecompose/commit/b7ff51e62cc4bb9cac875edfcb78c0babc200ce3))
* add an opt-in typed UI builder catalog for Home Assistant ([#705](https://github.com/yschimke/homeassistant-remotecompose/issues/705)) ([81f6043](https://github.com/yschimke/homeassistant-remotecompose/commit/81f6043b733ca35d67b89d0267fde56b7d162ab1))
* add native iOS dashboard app ([#668](https://github.com/yschimke/homeassistant-remotecompose/issues/668)) ([57eb8b3](https://github.com/yschimke/homeassistant-remotecompose/commit/57eb8b3454e6f76d3a84da0e46f8225cb588ba39))
* add Remote Compose launcher widget actions ([#572](https://github.com/yschimke/homeassistant-remotecompose/issues/572)) ([89c4d46](https://github.com/yschimke/homeassistant-remotecompose/commit/89c4d46e87825fb517598311250fc0d6279be117))
* add shared Terrazzo UI with desktop and Wasm hosts ([#701](https://github.com/yschimke/homeassistant-remotecompose/issues/701)) ([5923e55](https://github.com/yschimke/homeassistant-remotecompose/commit/5923e55a0e4782d3de6a538515f05ceefff6957a))
* **catalog:** broaden the design catalog to cards, layouts, dashboards + brand ([#421](https://github.com/yschimke/homeassistant-remotecompose/issues/421)) ([2e62e72](https://github.com/yschimke/homeassistant-remotecompose/commit/2e62e721b294f784110ba85f48c6de263c3e22a9))
* front the catalog with the full dashboard stack ([#642](https://github.com/yschimke/homeassistant-remotecompose/issues/642)) ([8a422d8](https://github.com/yschimke/homeassistant-remotecompose/commit/8a422d8d760b69ccb35224dbceb7e7b7ba920489))
* **previews:** non-parameterized button preview for the design catalog ([#420](https://github.com/yschimke/homeassistant-remotecompose/issues/420)) ([0f01c04](https://github.com/yschimke/homeassistant-remotecompose/commit/0f01c0404cf6d726c48ab5d74060679e38a55fe5))
* **previews:** publish a live bundle and Remote Compose docs for the design catalog ([#503](https://github.com/yschimke/homeassistant-remotecompose/issues/503)) ([1da15ab](https://github.com/yschimke/homeassistant-remotecompose/commit/1da15aba23b54588d9a2d673d57d8122b620d2be))
* publish desktop installers with application releases ([#712](https://github.com/yschimke/homeassistant-remotecompose/issues/712)) ([6c923b0](https://github.com/yschimke/homeassistant-remotecompose/commit/6c923b01187320d6aecdee0a382b740bb361b717))
* publish Terrazzo / HA-RemoteCompose design system report ([#416](https://github.com/yschimke/homeassistant-remotecompose/issues/416)) ([fcaa1fb](https://github.com/yschimke/homeassistant-remotecompose/commit/fcaa1fbeccee641959c70aeeda2b991ee85afbba))
* publish the Wasm Home Assistant app through GitHub Pages ([#715](https://github.com/yschimke/homeassistant-remotecompose/issues/715)) ([9977323](https://github.com/yschimke/homeassistant-remotecompose/commit/99773232ef67b06979e282a9415c8016c84f127f))
* support host-resolved remote material themes ([#571](https://github.com/yschimke/homeassistant-remotecompose/issues/571)) ([3fcc846](https://github.com/yschimke/homeassistant-remotecompose/commit/3fcc846d83941acff85589ea0e3afa71f2adc442))
* **wear:** emit the slot widget's RemoteCompose document as the preview's .rc IR ([#502](https://github.com/yschimke/homeassistant-remotecompose/issues/502)) ([ff0aefc](https://github.com/yschimke/homeassistant-remotecompose/commit/ff0aefc5124f236aa4ab91b2b068f1f596e20787))


### Bug Fixes

* **build:** align BouncyCastle by virtual platform instead of pinning 1.84 ([#500](https://github.com/yschimke/homeassistant-remotecompose/issues/500)) ([412ed51](https://github.com/yschimke/homeassistant-remotecompose/commit/412ed51483d94545e72acd5c069d1c65de8c4df7))
* **build:** resolve google-services.json by rootDir, not CWD-relative path ([#406](https://github.com/yschimke/homeassistant-remotecompose/issues/406)) ([5cc8bfd](https://github.com/yschimke/homeassistant-remotecompose/commit/5cc8bfd29cbf84446e2d631845fc982eb856ee8a))
* **ci:** unbreak the Compose Preview workflow on main ([#504](https://github.com/yschimke/homeassistant-remotecompose/issues/504)) ([fda3d92](https://github.com/yschimke/homeassistant-remotecompose/commit/fda3d92105dad40080deff7889f747e76bfeb76a))
* correct review-comment tool name and handle missing follow-up label ([#453](https://github.com/yschimke/homeassistant-remotecompose/issues/453)) ([2af1f88](https://github.com/yschimke/homeassistant-remotecompose/commit/2af1f882d836ca893b5c13ecc563afbd00a752e5))
* **deps:** update androidx ([#447](https://github.com/yschimke/homeassistant-remotecompose/issues/447)) ([ca9394e](https://github.com/yschimke/homeassistant-remotecompose/commit/ca9394eedb02c2898a78fbfe143936e94476e4ad))
* **deps:** update androidx ([#479](https://github.com/yschimke/homeassistant-remotecompose/issues/479)) ([d4e4a59](https://github.com/yschimke/homeassistant-remotecompose/commit/d4e4a5935f7ccf92aaf97b3c6777d80949d856e2))
* **deps:** update androidx ([#683](https://github.com/yschimke/homeassistant-remotecompose/issues/683)) ([f756836](https://github.com/yschimke/homeassistant-remotecompose/commit/f756836ac9b17306285f0517a46ce9685cb9ae9e))
* **deps:** update androidx to v1.2.0-beta01 ([#620](https://github.com/yschimke/homeassistant-remotecompose/issues/620)) ([e220e2b](https://github.com/yschimke/homeassistant-remotecompose/commit/e220e2b070487837c3fbbae8733e11a7e6b8d6e1))
* **deps:** update androidx to v1.2.0-rc01 ([#660](https://github.com/yschimke/homeassistant-remotecompose/issues/660)) ([0b1f1be](https://github.com/yschimke/homeassistant-remotecompose/commit/0b1f1bedc887476ea51c6f1a09cea1a93122808e))
* **deps:** update androidx-compose ([#661](https://github.com/yschimke/homeassistant-remotecompose/issues/661)) ([c1c15c0](https://github.com/yschimke/homeassistant-remotecompose/commit/c1c15c0ab43ba3b17f25874c6b3aa2fc60a431e2))
* **deps:** update androidx-wear to v1.7.0 ([#689](https://github.com/yschimke/homeassistant-remotecompose/issues/689)) ([ee0071e](https://github.com/yschimke/homeassistant-remotecompose/commit/ee0071e5425edcdf871b5c997defe360321dea0c))
* **deps:** update coil to v3.5.0 ([#433](https://github.com/yschimke/homeassistant-remotecompose/issues/433)) ([c5c4824](https://github.com/yschimke/homeassistant-remotecompose/commit/c5c4824f91a51e3212024f4777555023967d66d0))
* **deps:** update coil to v3.6.2 ([#651](https://github.com/yschimke/homeassistant-remotecompose/issues/651)) ([fc07699](https://github.com/yschimke/homeassistant-remotecompose/commit/fc0769924918b7918e7d57c34e22d081a9239e14))
* **deps:** update coil to v3.6.3 ([#676](https://github.com/yschimke/homeassistant-remotecompose/issues/676)) ([7da445b](https://github.com/yschimke/homeassistant-remotecompose/commit/7da445b9953e7eaa13017492586aa7a6deecd18f))
* **deps:** update compose-ai-tools ([#529](https://github.com/yschimke/homeassistant-remotecompose/issues/529)) ([e5ea7c9](https://github.com/yschimke/homeassistant-remotecompose/commit/e5ea7c9500d2f115e0e4f66165b779d9d44f9e21))
* **deps:** update compose-ai-tools ([#534](https://github.com/yschimke/homeassistant-remotecompose/issues/534)) ([7d5ac8b](https://github.com/yschimke/homeassistant-remotecompose/commit/7d5ac8bdc5408cdb2a9f209c7fa533927fdae118))
* **deps:** update compose-ai-tools ([#535](https://github.com/yschimke/homeassistant-remotecompose/issues/535)) ([8522ebe](https://github.com/yschimke/homeassistant-remotecompose/commit/8522ebe48007ead12074e26eeacdc56bf0acf51d))
* **deps:** update compose-ai-tools ([#536](https://github.com/yschimke/homeassistant-remotecompose/issues/536)) ([bdadb72](https://github.com/yschimke/homeassistant-remotecompose/commit/bdadb72991e7d1015c47e07eb0d1e36a2bac0e27))
* **deps:** update compose-ai-tools ([#540](https://github.com/yschimke/homeassistant-remotecompose/issues/540)) ([d2d96af](https://github.com/yschimke/homeassistant-remotecompose/commit/d2d96af5db4b3bdb415bd8e1740406c6c81f91d1))
* **deps:** update compose-ai-tools ([#557](https://github.com/yschimke/homeassistant-remotecompose/issues/557)) ([3896c05](https://github.com/yschimke/homeassistant-remotecompose/commit/3896c0529a3f7bbb1f0c835511f41575fcf4b896))
* **deps:** update compose-ai-tools ([#581](https://github.com/yschimke/homeassistant-remotecompose/issues/581)) ([e368c96](https://github.com/yschimke/homeassistant-remotecompose/commit/e368c965c95d5d8f38b22db22360ff7883cf4e42))
* **deps:** update compose-ai-tools ([#615](https://github.com/yschimke/homeassistant-remotecompose/issues/615)) ([cb5bf77](https://github.com/yschimke/homeassistant-remotecompose/commit/cb5bf77e547a496bf5ba408811b8efc60b89839e))
* **deps:** update compose-ai-tools ([#617](https://github.com/yschimke/homeassistant-remotecompose/issues/617)) ([5ea1fbf](https://github.com/yschimke/homeassistant-remotecompose/commit/5ea1fbfe20ebc8aa3d5c95df60e78ebe69bdabae))
* **deps:** update compose-ai-tools ([#631](https://github.com/yschimke/homeassistant-remotecompose/issues/631)) ([4267152](https://github.com/yschimke/homeassistant-remotecompose/commit/42671528907dc6a82bc2bf67d2d61df2f0896a71))
* **deps:** update compose-ai-tools ([#634](https://github.com/yschimke/homeassistant-remotecompose/issues/634)) ([01e94bf](https://github.com/yschimke/homeassistant-remotecompose/commit/01e94bf1b14a04c09f67c82abdaddae48f87f6e9))
* **deps:** update compose-ai-tools ([#671](https://github.com/yschimke/homeassistant-remotecompose/issues/671)) ([85cd477](https://github.com/yschimke/homeassistant-remotecompose/commit/85cd4778b22484ca9383713d47315c1489b68ee5))
* **deps:** update compose-ai-tools ([#698](https://github.com/yschimke/homeassistant-remotecompose/issues/698)) ([34b59e4](https://github.com/yschimke/homeassistant-remotecompose/commit/34b59e446ee11ccc10caee1fc5e2f72740eb7fb3))
* **deps:** update compose-ai-tools ([#699](https://github.com/yschimke/homeassistant-remotecompose/issues/699)) ([55e30bb](https://github.com/yschimke/homeassistant-remotecompose/commit/55e30bb9ece4ffae7a287ae5c5ba133a04d14964))
* **deps:** update compose-ai-tools to 1.8.0 ([#576](https://github.com/yschimke/homeassistant-remotecompose/issues/576)) ([e163fd7](https://github.com/yschimke/homeassistant-remotecompose/commit/e163fd7e9e451bad7ebca0d7d80c0c04675707d9))
* **deps:** update compose-ai-tools to 1.9.0 ([#578](https://github.com/yschimke/homeassistant-remotecompose/issues/578)) ([15ea22c](https://github.com/yschimke/homeassistant-remotecompose/commit/15ea22c3c8413b96cbd53cd90a741aebfea1f265))
* **deps:** update compose-ai-tools to v0.19.18 ([#511](https://github.com/yschimke/homeassistant-remotecompose/issues/511)) ([9b2ee5a](https://github.com/yschimke/homeassistant-remotecompose/commit/9b2ee5a4446c08d630bc63b0c73b0b9c53a4e929))
* **deps:** update compose-ai-tools to v0.19.19 ([#513](https://github.com/yschimke/homeassistant-remotecompose/issues/513)) ([9a7d888](https://github.com/yschimke/homeassistant-remotecompose/commit/9a7d8885dcf670afe127d4f68b5b9a6a3d99c738))
* **deps:** update compose-ai-tools to v0.19.19 ([#524](https://github.com/yschimke/homeassistant-remotecompose/issues/524)) ([4d09da9](https://github.com/yschimke/homeassistant-remotecompose/commit/4d09da96398b371c45cc326d82902b3db5572767))
* **deps:** update compose-ai-tools to v0.19.20 ([#525](https://github.com/yschimke/homeassistant-remotecompose/issues/525)) ([3c67fb6](https://github.com/yschimke/homeassistant-remotecompose/commit/3c67fb6dc7aae4117ebc02ef05a3f99f09af1e8c))
* **deps:** update compose-ai-tools to v0.19.21 ([#528](https://github.com/yschimke/homeassistant-remotecompose/issues/528)) ([808d3fa](https://github.com/yschimke/homeassistant-remotecompose/commit/808d3fa9857ae28e56cefa9cff84bfa85b264fb8))
* **deps:** update compose-ai-tools to v0.19.24 ([#530](https://github.com/yschimke/homeassistant-remotecompose/issues/530)) ([7fcd947](https://github.com/yschimke/homeassistant-remotecompose/commit/7fcd9472bbcafcbdc80eec7a03c95d68966a1a17))
* **deps:** update compose-ai-tools to v0.19.25 ([#531](https://github.com/yschimke/homeassistant-remotecompose/issues/531)) ([53efb10](https://github.com/yschimke/homeassistant-remotecompose/commit/53efb10ddf56070d6490d23419deee1ab80cccc7))
* **deps:** update compose-ai-tools to v0.19.26 ([#533](https://github.com/yschimke/homeassistant-remotecompose/issues/533)) ([1c124d4](https://github.com/yschimke/homeassistant-remotecompose/commit/1c124d47f6c4770727697c87ecbd5b06803af2c2))
* **deps:** update compose-ai-tools to v0.19.31 ([#537](https://github.com/yschimke/homeassistant-remotecompose/issues/537)) ([a7caca6](https://github.com/yschimke/homeassistant-remotecompose/commit/a7caca6193e555866fa8ee3d14e2670b6313aafa))
* **deps:** update compose-ai-tools to v0.19.34 ([#538](https://github.com/yschimke/homeassistant-remotecompose/issues/538)) ([14b4975](https://github.com/yschimke/homeassistant-remotecompose/commit/14b49756303d0ac8f85c8a684085f5bfe4134cc0))
* **deps:** update compose-ai-tools to v0.19.4 ([#492](https://github.com/yschimke/homeassistant-remotecompose/issues/492)) ([798eebf](https://github.com/yschimke/homeassistant-remotecompose/commit/798eebf849435ff312670bf99b59adc538c93c39))
* **deps:** update compose-ai-tools to v0.19.48 ([#543](https://github.com/yschimke/homeassistant-remotecompose/issues/543)) ([1e081e4](https://github.com/yschimke/homeassistant-remotecompose/commit/1e081e4678bf775855970c7782ce22490b8383c4))
* **deps:** update compose-ai-tools to v0.19.52 ([#545](https://github.com/yschimke/homeassistant-remotecompose/issues/545)) ([14f8efd](https://github.com/yschimke/homeassistant-remotecompose/commit/14f8efd7044c8b7ad6132be8dd435acfce14b9c0))
* **deps:** update compose-ai-tools to v0.19.53 ([#550](https://github.com/yschimke/homeassistant-remotecompose/issues/550)) ([1dff1da](https://github.com/yschimke/homeassistant-remotecompose/commit/1dff1dab03f7e690876c003dfea4b04afbcdffef))
* **deps:** update compose-ai-tools to v0.19.56 ([#558](https://github.com/yschimke/homeassistant-remotecompose/issues/558)) ([c68ad2a](https://github.com/yschimke/homeassistant-remotecompose/commit/c68ad2a64af662a02aa0be9a7bc322ab336cd876))
* **deps:** update compose-ai-tools to v0.19.58 ([#559](https://github.com/yschimke/homeassistant-remotecompose/issues/559)) ([8680419](https://github.com/yschimke/homeassistant-remotecompose/commit/8680419456fe4ee6727d5dd0e894f644f9e95544))
* **deps:** update compose-ai-tools to v0.19.6 ([#505](https://github.com/yschimke/homeassistant-remotecompose/issues/505)) ([6afcef2](https://github.com/yschimke/homeassistant-remotecompose/commit/6afcef2dbb686b3f346d9b1c0332a44cc5b69965))
* **deps:** update compose-ai-tools to v0.19.61 ([#562](https://github.com/yschimke/homeassistant-remotecompose/issues/562)) ([3066aa0](https://github.com/yschimke/homeassistant-remotecompose/commit/3066aa0c233d2126517cc4488ca5048343439c60))
* **deps:** update compose-ai-tools to v0.19.7 ([#506](https://github.com/yschimke/homeassistant-remotecompose/issues/506)) ([b928aec](https://github.com/yschimke/homeassistant-remotecompose/commit/b928aec56b22ffb08ec0ab3251be49207ab57a62))
* **deps:** update compose-ai-tools to v1 ([#570](https://github.com/yschimke/homeassistant-remotecompose/issues/570)) ([ea0e91b](https://github.com/yschimke/homeassistant-remotecompose/commit/ea0e91bdf1200ec6f88ad90ade89d0811e656d87))
* **deps:** update compose-ai-tools to v1.10.0 ([#579](https://github.com/yschimke/homeassistant-remotecompose/issues/579)) ([69cebde](https://github.com/yschimke/homeassistant-remotecompose/commit/69cebded8441fc92098dc05c2ff6f74b07d99b35))
* **deps:** update compose-ai-tools to v1.12.0 ([#584](https://github.com/yschimke/homeassistant-remotecompose/issues/584)) ([d060559](https://github.com/yschimke/homeassistant-remotecompose/commit/d0605593157771a6fe6822e6ef9424f1990bf08f))
* **deps:** update compose-ai-tools to v1.13.0 ([#585](https://github.com/yschimke/homeassistant-remotecompose/issues/585)) ([c6ffb0e](https://github.com/yschimke/homeassistant-remotecompose/commit/c6ffb0eacd9ccb7b0af5a78deeab48c5f0570786))
* **deps:** update compose-ai-tools to v1.14.0 ([#586](https://github.com/yschimke/homeassistant-remotecompose/issues/586)) ([9bd2f6f](https://github.com/yschimke/homeassistant-remotecompose/commit/9bd2f6fceaaafca663af2a0bc3139615036e4be4))
* **deps:** update compose-ai-tools to v1.14.1 ([#587](https://github.com/yschimke/homeassistant-remotecompose/issues/587)) ([b51a0b0](https://github.com/yschimke/homeassistant-remotecompose/commit/b51a0b087c5a3c61a4d8f7b7fa8bb0d65610d204))
* **deps:** update compose-ai-tools to v1.15.0 ([#589](https://github.com/yschimke/homeassistant-remotecompose/issues/589)) ([c38d7b0](https://github.com/yschimke/homeassistant-remotecompose/commit/c38d7b075bc3a38aa8cea734a27cc8d3963e1f16))
* **deps:** update compose-ai-tools to v1.23.0 ([#590](https://github.com/yschimke/homeassistant-remotecompose/issues/590)) ([4dd6a26](https://github.com/yschimke/homeassistant-remotecompose/commit/4dd6a26bbb095b04f5535dd4b35e2c01103b4a8c))
* **deps:** update compose-ai-tools to v1.24.0 ([#592](https://github.com/yschimke/homeassistant-remotecompose/issues/592)) ([3bd622e](https://github.com/yschimke/homeassistant-remotecompose/commit/3bd622e70a05774620ea08da9ee5191b6b56f315))
* **deps:** update compose-ai-tools to v1.25.0 ([#594](https://github.com/yschimke/homeassistant-remotecompose/issues/594)) ([bac2e97](https://github.com/yschimke/homeassistant-remotecompose/commit/bac2e97178f88e5f4e5aa90a2213a56940dd977d))
* **deps:** update compose-ai-tools to v1.27.0 ([#597](https://github.com/yschimke/homeassistant-remotecompose/issues/597)) ([c85a63d](https://github.com/yschimke/homeassistant-remotecompose/commit/c85a63d9b764de24e1e92343a09ebc23e2cf95b5))
* **deps:** update compose-ai-tools to v1.28.0 ([#598](https://github.com/yschimke/homeassistant-remotecompose/issues/598)) ([1a2303f](https://github.com/yschimke/homeassistant-remotecompose/commit/1a2303fc1e657b1c39ba70b59185589d2ec3c7d9))
* **deps:** update compose-ai-tools to v1.29.0 ([#599](https://github.com/yschimke/homeassistant-remotecompose/issues/599)) ([eb98628](https://github.com/yschimke/homeassistant-remotecompose/commit/eb98628bc72e8dc831ba7fe5b30f402dd82efc07))
* **deps:** update compose-ai-tools to v1.30.0 ([#600](https://github.com/yschimke/homeassistant-remotecompose/issues/600)) ([68fd30e](https://github.com/yschimke/homeassistant-remotecompose/commit/68fd30e32bf0cc27356f9c0d733ef72eb3b56e7e))
* **deps:** update compose-ai-tools to v1.31.0 ([#601](https://github.com/yschimke/homeassistant-remotecompose/issues/601)) ([d18bc0f](https://github.com/yschimke/homeassistant-remotecompose/commit/d18bc0f90328172fbe47ae310966d8e55328d61c))
* **deps:** update compose-ai-tools to v1.32.0 ([#602](https://github.com/yschimke/homeassistant-remotecompose/issues/602)) ([5ef93ef](https://github.com/yschimke/homeassistant-remotecompose/commit/5ef93ef395912e1e07d7cf1dc9f494b576e8e989))
* **deps:** update compose-ai-tools to v1.39.0 ([#612](https://github.com/yschimke/homeassistant-remotecompose/issues/612)) ([0a1fc36](https://github.com/yschimke/homeassistant-remotecompose/commit/0a1fc367d9aa6cb6c1f9f39aeb24775ec7eda577))
* **deps:** update compose-ai-tools to v1.43.0 ([#614](https://github.com/yschimke/homeassistant-remotecompose/issues/614)) ([fce07c6](https://github.com/yschimke/homeassistant-remotecompose/commit/fce07c6b3a537c4c151c37a18203271a0a8cfdd7))
* **deps:** update compose-ai-tools to v1.46.2 ([#616](https://github.com/yschimke/homeassistant-remotecompose/issues/616)) ([e81a1e4](https://github.com/yschimke/homeassistant-remotecompose/commit/e81a1e482c84265d08054e86558ad1da39cca4c7))
* **deps:** update compose-ai-tools to v1.72.0 ([#618](https://github.com/yschimke/homeassistant-remotecompose/issues/618)) ([88fdba9](https://github.com/yschimke/homeassistant-remotecompose/commit/88fdba91df8f556747a7b035ace7904435b0adc4))
* **deps:** update compose-ai-tools to v1.74.0 ([#632](https://github.com/yschimke/homeassistant-remotecompose/issues/632)) ([c3f8cd3](https://github.com/yschimke/homeassistant-remotecompose/commit/c3f8cd391b7ce9e50c4e6bb69e83669c28dd7d16))
* **deps:** update compose-ai-tools to v1.79.0 ([#636](https://github.com/yschimke/homeassistant-remotecompose/issues/636)) ([e2ea052](https://github.com/yschimke/homeassistant-remotecompose/commit/e2ea052a805e407cc66e63d93d27ee2a2955e108))
* **deps:** update compose-ai-tools to v1.8.0 ([#575](https://github.com/yschimke/homeassistant-remotecompose/issues/575)) ([72c6d94](https://github.com/yschimke/homeassistant-remotecompose/commit/72c6d941f244d3d712c6029ba54d6de3147adc12))
* **deps:** update compose-ai-tools to v1.80.0 ([#637](https://github.com/yschimke/homeassistant-remotecompose/issues/637)) ([8208e5d](https://github.com/yschimke/homeassistant-remotecompose/commit/8208e5dd3d3ca314f660f29a0de9e928568850e4))
* **deps:** update compose-ai-tools to v1.81.0 ([#638](https://github.com/yschimke/homeassistant-remotecompose/issues/638)) ([f9a15fc](https://github.com/yschimke/homeassistant-remotecompose/commit/f9a15fcaa39d8c500911cdb4f3c2b3421ff20eab))
* **deps:** update compose-ai-tools to v1.82.0 ([#639](https://github.com/yschimke/homeassistant-remotecompose/issues/639)) ([55834ad](https://github.com/yschimke/homeassistant-remotecompose/commit/55834ad49d64906c0221bdec86f74ee77a2f6f4d))
* **deps:** update compose-ai-tools to v1.83.0 ([#643](https://github.com/yschimke/homeassistant-remotecompose/issues/643)) ([df411b8](https://github.com/yschimke/homeassistant-remotecompose/commit/df411b80a6e28e004aa16213144c49565302b069))
* **deps:** update compose-ai-tools to v1.84.0 ([#644](https://github.com/yschimke/homeassistant-remotecompose/issues/644)) ([ce9f2e5](https://github.com/yschimke/homeassistant-remotecompose/commit/ce9f2e5065ea3489b925d73f53d2987b35d4c404))
* **deps:** update compose-ai-tools to v1.85.0 ([#645](https://github.com/yschimke/homeassistant-remotecompose/issues/645)) ([c5e07f0](https://github.com/yschimke/homeassistant-remotecompose/commit/c5e07f0487b3c9b6a39c48db42e8d15be136e8e9))
* **deps:** update compose-ai-tools to v1.9.0 ([#577](https://github.com/yschimke/homeassistant-remotecompose/issues/577)) ([d2fc4ec](https://github.com/yschimke/homeassistant-remotecompose/commit/d2fc4ecdc1a2fec4f415e08f9d1f4e986665b400))
* **deps:** update compose-ai-tools to v2 ([#670](https://github.com/yschimke/homeassistant-remotecompose/issues/670)) ([c86d973](https://github.com/yschimke/homeassistant-remotecompose/commit/c86d9731ae2536236b37021dd291a13492e0caf8))
* **deps:** update dependency androidx.compose:compose-bom to v2026.06.01 ([#448](https://github.com/yschimke/homeassistant-remotecompose/issues/448)) ([9624ed1](https://github.com/yschimke/homeassistant-remotecompose/commit/9624ed15f4aa6ebfde4a698cce852d0df1927be8))
* **deps:** update dependency androidx.compose:compose-bom to v2026.08.00 ([#569](https://github.com/yschimke/homeassistant-remotecompose/issues/569)) ([53008f4](https://github.com/yschimke/homeassistant-remotecompose/commit/53008f4d5865dd18276f199a8ba576d282c17bd0))
* **deps:** update dependency androidx.compose.material3:material3 to v1.5.0-alpha26 ([#582](https://github.com/yschimke/homeassistant-remotecompose/issues/582)) ([275cb7f](https://github.com/yschimke/homeassistant-remotecompose/commit/275cb7f761d940e6cb8cf9705099a27efc692752))
* **deps:** update dependency androidx.compose.material3:material3 to v1.5.0-alpha27 ([#621](https://github.com/yschimke/homeassistant-remotecompose/issues/621)) ([2db9e53](https://github.com/yschimke/homeassistant-remotecompose/commit/2db9e537d476dd830af436947dfd385e962e6aa7))
* **deps:** update dependency androidx.compose.material3:material3 to v1.5.0-alpha29 ([#684](https://github.com/yschimke/homeassistant-remotecompose/issues/684)) ([5c13260](https://github.com/yschimke/homeassistant-remotecompose/commit/5c132609195208ac5521098d46c000e58f19c4c0))
* **deps:** update dependency androidx.navigation3:navigation3-runtime to v1.2.0-alpha04 ([#409](https://github.com/yschimke/homeassistant-remotecompose/issues/409)) ([befd1f0](https://github.com/yschimke/homeassistant-remotecompose/commit/befd1f0f5402e7296fcb9a032e08d26a4172d252))
* **deps:** update dependency androidx.navigation3:navigation3-ui to v1.2.0-alpha04 ([#410](https://github.com/yschimke/homeassistant-remotecompose/issues/410)) ([8c302c6](https://github.com/yschimke/homeassistant-remotecompose/commit/8c302c69b87895d5427a0323691cc0bb2edb2622))
* **deps:** update dependency ch.qos.logback:logback-classic to v1.5.37 ([#412](https://github.com/yschimke/homeassistant-remotecompose/issues/412)) ([e105faf](https://github.com/yschimke/homeassistant-remotecompose/commit/e105faf0a60dd25a45f92e93695a99c27fd24e07))
* **deps:** update dependency ch.qos.logback:logback-classic to v1.5.38 ([#470](https://github.com/yschimke/homeassistant-remotecompose/issues/470)) ([7bb7b5f](https://github.com/yschimke/homeassistant-remotecompose/commit/7bb7b5f18acc472c600c616957624eb36598db81))
* **deps:** update dependency ch.qos.logback:logback-classic to v1.6.1 ([#519](https://github.com/yschimke/homeassistant-remotecompose/issues/519)) ([816ca95](https://github.com/yschimke/homeassistant-remotecompose/commit/816ca9500f2a198c0c02a666a329160286d9d993))
* **deps:** update dependency ch.qos.logback:logback-classic to v1.6.3 ([#567](https://github.com/yschimke/homeassistant-remotecompose/issues/567)) ([db99357](https://github.com/yschimke/homeassistant-remotecompose/commit/db9935769483f12d6a0cc4c8420993bd2e61df52))
* **deps:** update dependency ch.qos.logback:logback-classic to v1.6.4 ([#685](https://github.com/yschimke/homeassistant-remotecompose/issues/685)) ([7db647e](https://github.com/yschimke/homeassistant-remotecompose/commit/7db647efe6c55f0e6cbe709283aa44936c47ac3b))
* **deps:** update dependency ch.qos.logback:logback-classic to v1.6.5 ([#695](https://github.com/yschimke/homeassistant-remotecompose/issues/695)) ([ed8d0c6](https://github.com/yschimke/homeassistant-remotecompose/commit/ed8d0c6946be839109c509aa7c926e8ed5022396))
* **deps:** update dependency com.google.firebase:firebase-bom to v34.15.0 ([#439](https://github.com/yschimke/homeassistant-remotecompose/issues/439)) ([0d96914](https://github.com/yschimke/homeassistant-remotecompose/commit/0d96914db910cd69e03ce411b6021745a0814cf9))
* **deps:** update dependency com.google.firebase:firebase-bom to v34.16.0 ([#484](https://github.com/yschimke/homeassistant-remotecompose/issues/484)) ([bb508e3](https://github.com/yschimke/homeassistant-remotecompose/commit/bb508e37e92593f512542df8104cbd839bbf67a2))
* **deps:** update dependency com.google.firebase:firebase-bom to v34.17.0 ([#520](https://github.com/yschimke/homeassistant-remotecompose/issues/520)) ([11aa017](https://github.com/yschimke/homeassistant-remotecompose/commit/11aa01780d978ee779df60f70b7b5d07705ba5f9))
* **deps:** update dependency com.google.firebase:firebase-bom to v34.18.0 ([#608](https://github.com/yschimke/homeassistant-remotecompose/issues/608)) ([3131a94](https://github.com/yschimke/homeassistant-remotecompose/commit/3131a945549163d2c2fd7f6498cb9b8755aaf9d7))
* **deps:** update dependency com.google.firebase:firebase-bom to v34.19.0 ([#664](https://github.com/yschimke/homeassistant-remotecompose/issues/664)) ([8af054a](https://github.com/yschimke/homeassistant-remotecompose/commit/8af054a8c6de1575545b651185aa61b1facc9a60))
* **deps:** update dependency com.google.firebase:firebase-crashlytics-gradle to v3.0.8 ([#606](https://github.com/yschimke/homeassistant-remotecompose/issues/606)) ([ec03993](https://github.com/yschimke/homeassistant-remotecompose/commit/ec039930f3dc745b4556dafd0efb8f783371f869))
* **deps:** update dependency com.google.gms:google-services to v4.5.0 ([#440](https://github.com/yschimke/homeassistant-remotecompose/issues/440)) ([8642e92](https://github.com/yschimke/homeassistant-remotecompose/commit/8642e92f4689ad81e07bb88361794e1d75d26b49))
* **deps:** update dependency com.materialkolor:material-kolor to v5 ([#486](https://github.com/yschimke/homeassistant-remotecompose/issues/486)) ([cf2cf30](https://github.com/yschimke/homeassistant-remotecompose/commit/cf2cf3042daa13ae210a26be5a9bb74dbd610ef0))
* **deps:** update dependency com.materialkolor:material-kolor to v5.0.1 ([#622](https://github.com/yschimke/homeassistant-remotecompose/issues/622)) ([1a56384](https://github.com/yschimke/homeassistant-remotecompose/commit/1a56384e607a4e67ec8165ede121bd22ce4e712f))
* **deps:** update dependency ee.schimke.composeai:data-render-core to v2.10.0 ([#647](https://github.com/yschimke/homeassistant-remotecompose/issues/647)) ([924fc78](https://github.com/yschimke/homeassistant-remotecompose/commit/924fc78895b85601693c8dc7909b00b38ffc81f0))
* **deps:** update dependency ee.schimke.composeai:data-render-core to v2.11.0 ([#652](https://github.com/yschimke/homeassistant-remotecompose/issues/652)) ([699cdc9](https://github.com/yschimke/homeassistant-remotecompose/commit/699cdc95c28cf3961e019363554a606c29d839b0))
* **deps:** update dependency ee.schimke.composeai:data-render-core to v2.14.0 ([#653](https://github.com/yschimke/homeassistant-remotecompose/issues/653)) ([9c031fb](https://github.com/yschimke/homeassistant-remotecompose/commit/9c031fbfa43c0d1b30ea3acd72f6bb3398373f4c))
* **deps:** update dependency ee.schimke.composeai:data-render-core to v2.15.0 ([#654](https://github.com/yschimke/homeassistant-remotecompose/issues/654)) ([0f44ee4](https://github.com/yschimke/homeassistant-remotecompose/commit/0f44ee4c9b1eaf81a79cb21a07563ed0e3c3b400))
* **deps:** update dependency ee.schimke.composeai:data-render-core to v2.16.0 ([#655](https://github.com/yschimke/homeassistant-remotecompose/issues/655)) ([38b2563](https://github.com/yschimke/homeassistant-remotecompose/commit/38b25636104a90e324e3a31db9886d95808acf61))
* **deps:** update dependency ee.schimke.composeai:data-render-core to v2.17.0 ([#656](https://github.com/yschimke/homeassistant-remotecompose/issues/656)) ([be9eb48](https://github.com/yschimke/homeassistant-remotecompose/commit/be9eb48766de8dbed484d840507b14f886c19856))
* **deps:** update dependency ee.schimke.composeai:data-render-core to v2.18.0 ([#657](https://github.com/yschimke/homeassistant-remotecompose/issues/657)) ([859b30a](https://github.com/yschimke/homeassistant-remotecompose/commit/859b30a7bf2b2737c9ce16076415406cb9295ddd))
* **deps:** update dependency ee.schimke.composeai:data-render-core to v2.19.0 ([#666](https://github.com/yschimke/homeassistant-remotecompose/issues/666)) ([eab81e8](https://github.com/yschimke/homeassistant-remotecompose/commit/eab81e894901349c86f5617bed250899c5c140e8))
* **deps:** update dependency ee.schimke.composeai:data-render-core to v2.20.0 ([#667](https://github.com/yschimke/homeassistant-remotecompose/issues/667)) ([1856eac](https://github.com/yschimke/homeassistant-remotecompose/commit/1856eac1fab750c048f20c82b1cb50258d70456d))
* **deps:** update dependency ee.schimke.composeai:data-render-core to v2.7.0 ([#640](https://github.com/yschimke/homeassistant-remotecompose/issues/640)) ([6e776ab](https://github.com/yschimke/homeassistant-remotecompose/commit/6e776ab10d0dfe4e53ebaff36ac7cb0aa5016776))
* **deps:** update dependency ee.schimke.composeai:data-render-core to v2.8.0 ([#641](https://github.com/yschimke/homeassistant-remotecompose/issues/641)) ([75d6e19](https://github.com/yschimke/homeassistant-remotecompose/commit/75d6e19f8e57baa16e7a313bbd50f52414a38b47))
* **deps:** update dependency ee.schimke.composeai:data-render-core to v2.9.0 ([#646](https://github.com/yschimke/homeassistant-remotecompose/issues/646)) ([e2cb715](https://github.com/yschimke/homeassistant-remotecompose/commit/e2cb71538120938e29da665346e6addedea12ac7))
* **deps:** update dependency ee.schimke.composeai:data-render-core to v3 ([#691](https://github.com/yschimke/homeassistant-remotecompose/issues/691)) ([0263845](https://github.com/yschimke/homeassistant-remotecompose/commit/0263845c9dad0b427aaa5e9576cbe6284ebbe8ef))
* **deps:** update dependency ee.schimke.composeai:data-render-core to v3.15.0 ([#693](https://github.com/yschimke/homeassistant-remotecompose/issues/693)) ([0daad80](https://github.com/yschimke/homeassistant-remotecompose/commit/0daad80f6d4f0edd449e9524a95a37292328826e))
* **deps:** update dependency ee.schimke.composeai:data-render-core to v3.23.1 ([#697](https://github.com/yschimke/homeassistant-remotecompose/issues/697)) ([9b50a14](https://github.com/yschimke/homeassistant-remotecompose/commit/9b50a142d68816ef554e7a2e713f97c52398853b))
* **deps:** update dependency ee.schimke.composeai:data-render-core to v3.7.0 ([#692](https://github.com/yschimke/homeassistant-remotecompose/issues/692)) ([064a6df](https://github.com/yschimke/homeassistant-remotecompose/commit/064a6dff2bb975e159982c4edf95a43982b1acdb))
* **deps:** update dependency ee.schimke.composeai:preview-annotations to v0.16.15 ([#441](https://github.com/yschimke/homeassistant-remotecompose/issues/441)) ([bc74d08](https://github.com/yschimke/homeassistant-remotecompose/commit/bc74d083f9d40ecb352f48b135f98eeb2cbb60f6))
* **deps:** update dependency ee.schimke.composeai:preview-annotations to v0.16.24 ([#460](https://github.com/yschimke/homeassistant-remotecompose/issues/460)) ([6792fa9](https://github.com/yschimke/homeassistant-remotecompose/commit/6792fa903b85cbfdd95bef8fc35df71f0c955369))
* **deps:** update dependency ee.schimke.composeai:preview-annotations to v0.16.44 ([#471](https://github.com/yschimke/homeassistant-remotecompose/issues/471)) ([7c76db1](https://github.com/yschimke/homeassistant-remotecompose/commit/7c76db1b5cb047a0988c91cfeb8ac575fc76544f))
* **deps:** update dependency ee.schimke.composeai:preview-annotations to v0.19.8 ([#508](https://github.com/yschimke/homeassistant-remotecompose/issues/508)) ([0aabb0c](https://github.com/yschimke/homeassistant-remotecompose/commit/0aabb0ce47d5322b5df81f60144f23938b69e96a))
* **deps:** update dependency org.jetbrains:markdown to v0.7.12 ([#649](https://github.com/yschimke/homeassistant-remotecompose/issues/649)) ([d6d871d](https://github.com/yschimke/homeassistant-remotecompose/commit/d6d871da5bf3927dc51f846d8d12b621d1fc3632))
* **deps:** update dependency org.jetbrains:markdown to v0.7.15 ([#686](https://github.com/yschimke/homeassistant-remotecompose/issues/686)) ([6b32adc](https://github.com/yschimke/homeassistant-remotecompose/commit/6b32adc9e88410f9de0c234093c454eb53813848))
* **deps:** update dependency org.jetbrains:markdown to v0.7.5 ([#425](https://github.com/yschimke/homeassistant-remotecompose/issues/425)) ([7a3957b](https://github.com/yschimke/homeassistant-remotecompose/commit/7a3957b15275cb2c6fe3d1e20b172d2f8a894d55))
* **deps:** update dependency org.jetbrains:markdown to v0.7.7 ([#473](https://github.com/yschimke/homeassistant-remotecompose/issues/473)) ([251b717](https://github.com/yschimke/homeassistant-remotecompose/commit/251b717706f49c49bb86de7efa39810b2481c7bc))
* **deps:** update dependency org.jetbrains:markdown to v0.7.8 ([#516](https://github.com/yschimke/homeassistant-remotecompose/issues/516)) ([2b21dc0](https://github.com/yschimke/homeassistant-remotecompose/commit/2b21dc0e586364e3bb686b4be94949b483cefe9d))
* **deps:** update dependency org.jetbrains:markdown to v0.7.9 ([#607](https://github.com/yschimke/homeassistant-remotecompose/issues/607)) ([56ade1e](https://github.com/yschimke/homeassistant-remotecompose/commit/56ade1eea14547062c6dd6f5ab1f820e3667fd4f))
* **deps:** update kotlin to v2.4.0 ([#432](https://github.com/yschimke/homeassistant-remotecompose/issues/432)) ([0c8a353](https://github.com/yschimke/homeassistant-remotecompose/commit/0c8a353628c41e621052cdee20b8437a1b65e5b8))
* **deps:** update kotlin to v2.4.10 ([#480](https://github.com/yschimke/homeassistant-remotecompose/issues/480)) ([08527cf](https://github.com/yschimke/homeassistant-remotecompose/commit/08527cf28e28bc2e5efdd1fbe524448bf8d3c40b))
* **deps:** update kotlin to v2.4.20 ([#662](https://github.com/yschimke/homeassistant-remotecompose/issues/662)) ([4db3fd3](https://github.com/yschimke/homeassistant-remotecompose/commit/4db3fd34420f0b1e7d713eb0b026f4ee41cce8ca))
* **deps:** update ktfmt.gradle to v0.27.0 ([#554](https://github.com/yschimke/homeassistant-remotecompose/issues/554)) ([dd9ac9a](https://github.com/yschimke/homeassistant-remotecompose/commit/dd9ac9ac7dce920244b14dc9a44f62196d432d91))
* **deps:** update ktor to v3.5.1 ([#427](https://github.com/yschimke/homeassistant-remotecompose/issues/427)) ([c56c381](https://github.com/yschimke/homeassistant-remotecompose/commit/c56c3816e334b3c9cc524c14a2ffe456db36d415))
* **deps:** update ktor to v3.5.2 ([#517](https://github.com/yschimke/homeassistant-remotecompose/issues/517)) ([39811ef](https://github.com/yschimke/homeassistant-remotecompose/commit/39811ef0f8901d730001efd412917f8ab70b5a80))
* **deps:** update ktor to v3.6.0 ([#690](https://github.com/yschimke/homeassistant-remotecompose/issues/690)) ([7bc056e](https://github.com/yschimke/homeassistant-remotecompose/commit/7bc056e3f6ed5a20f9051788350fcd0d849334e1))
* **deps:** update mockserver to v7 ([#445](https://github.com/yschimke/homeassistant-remotecompose/issues/445)) ([f652f06](https://github.com/yschimke/homeassistant-remotecompose/commit/f652f06ea3b4e5ddc7134e457887399114c48a92))
* **deps:** update mockserver to v7.4.0 ([#461](https://github.com/yschimke/homeassistant-remotecompose/issues/461)) ([34f9a49](https://github.com/yschimke/homeassistant-remotecompose/commit/34f9a4972b39444df5a2d41748ded6fae776ead1))
* **deps:** update mockserver to v7.5.0 ([#521](https://github.com/yschimke/homeassistant-remotecompose/issues/521)) ([0dc98c9](https://github.com/yschimke/homeassistant-remotecompose/commit/0dc98c928791d359bdfd721349b7bab7aa4fbaed))
* **deps:** update mockserver to v7.6.0 ([#609](https://github.com/yschimke/homeassistant-remotecompose/issues/609)) ([89987ee](https://github.com/yschimke/homeassistant-remotecompose/commit/89987eea81457c367950f11a65b1db11b6abfc23))
* **deps:** update okhttp monorepo to v5.4.0 ([#443](https://github.com/yschimke/homeassistant-remotecompose/issues/443)) ([67c2453](https://github.com/yschimke/homeassistant-remotecompose/commit/67c2453d57a147b0ca9e525c2f2d8dd1f33eebb2))
* **deps:** update okhttp to v5.5.0 ([#583](https://github.com/yschimke/homeassistant-remotecompose/issues/583)) ([03b4975](https://github.com/yschimke/homeassistant-remotecompose/commit/03b497556277349be87b59b20ba1a33b8562c54c))
* **deps:** update remote-compose ([#663](https://github.com/yschimke/homeassistant-remotecompose/issues/663)) ([03f92df](https://github.com/yschimke/homeassistant-remotecompose/commit/03f92df586a51e3bbdc2cc9ff07ef37dfbf6f055))
* **deps:** update remote-compose ([#687](https://github.com/yschimke/homeassistant-remotecompose/issues/687)) ([e772533](https://github.com/yschimke/homeassistant-remotecompose/commit/e77253367aa43c9aa339c26e782f312dfff47c32))
* **deps:** update remote-compose to 1.0.0-alpha14 ([#455](https://github.com/yschimke/homeassistant-remotecompose/issues/455)) ([cbb1c26](https://github.com/yschimke/homeassistant-remotecompose/commit/cbb1c26b6daa69f3d4e391d737d4dbc908148320))
* **deps:** update remote-compose to v1.0.0-alpha15 ([#481](https://github.com/yschimke/homeassistant-remotecompose/issues/481)) ([c9f8229](https://github.com/yschimke/homeassistant-remotecompose/commit/c9f822916102a647c2fe0488b541480d63567b50))
* **deps:** version data-render-core on its own line, and take plugin 1.71.0 ([#625](https://github.com/yschimke/homeassistant-remotecompose/issues/625)) ([1480663](https://github.com/yschimke/homeassistant-remotecompose/commit/1480663da2fe9491a83d015008c84bdf2c6a38ef))
* **design-artifacts:** resolve the render CLI from the catalog pin ([#532](https://github.com/yschimke/homeassistant-remotecompose/issues/532)) ([c4bda6c](https://github.com/yschimke/homeassistant-remotecompose/commit/c4bda6cc341a640137b703179fa209713b030a33))
* **integration:** match rendered PNGs around the filename digest ([#628](https://github.com/yschimke/homeassistant-remotecompose/issues/628)) ([0b73959](https://github.com/yschimke/homeassistant-remotecompose/commit/0b73959aaecaba3b3f2bf8798857c537a840095b))
* keep manual release builds from publishing desktop assets ([#714](https://github.com/yschimke/homeassistant-remotecompose/issues/714)) ([3f132a5](https://github.com/yschimke/homeassistant-remotecompose/commit/3f132a5c6ff6a12d4be4bf767216ef72ba954241))
* **preview:** align BouncyCastle on the compose-preview render classpath ([#495](https://github.com/yschimke/homeassistant-remotecompose/issues/495)) ([ff67f9b](https://github.com/yschimke/homeassistant-remotecompose/commit/ff67f9b80738ea6832a9d87ce19d3befb5876609))
* **previews:** roll back compose-preview 0.19.19 ([#523](https://github.com/yschimke/homeassistant-remotecompose/issues/523)) ([5ca2a70](https://github.com/yschimke/homeassistant-remotecompose/commit/5ca2a70dbd3d095642d3afe9981d7653d8700822))
* **previews:** stabilize remote document captures ([#512](https://github.com/yschimke/homeassistant-remotecompose/issues/512)) ([94eda31](https://github.com/yschimke/homeassistant-remotecompose/commit/94eda312748589af3fbf370df9a0dba6ab2e0b3c))
* **previews:** stop flaky card-history and animated-card screenshots ([#419](https://github.com/yschimke/homeassistant-remotecompose/issues/419)) ([6462ba1](https://github.com/yschimke/homeassistant-remotecompose/commit/6462ba19453dacb22934bfc49697b8dcdbe547b8))
* **previews:** update compose-preview to 0.19.20 ([#527](https://github.com/yschimke/homeassistant-remotecompose/issues/527)) ([5c1c0f8](https://github.com/yschimke/homeassistant-remotecompose/commit/5c1c0f8c0df87ca10b1b241de52870bdb059c2a7))
* **rc-components:** build themed colours without a constant so ColorTheme is written ([#573](https://github.com/yschimke/homeassistant-remotecompose/issues/573)) ([e40d5a9](https://github.com/yschimke/homeassistant-remotecompose/commit/e40d5a969b443cdac2fe8cd2c54eea72082d0102))
* render and validate distinct UID themes ([#713](https://github.com/yschimke/homeassistant-remotecompose/issues/713)) ([7bff59c](https://github.com/yschimke/homeassistant-remotecompose/commit/7bff59c501a0fb62706eb5f997c5164e5041c894))
* restore colors in native iOS cards ([#669](https://github.com/yschimke/homeassistant-remotecompose/issues/669)) ([ff8944a](https://github.com/yschimke/homeassistant-remotecompose/commit/ff8944a81e735dfe41b2fd336b7ae67b4a56bad3))
* use semantics-capturing previews in the HA design catalog ([#417](https://github.com/yschimke/homeassistant-remotecompose/issues/417)) ([fd80a2b](https://github.com/yschimke/homeassistant-remotecompose/commit/fd80a2bc149ee7cf68995e04e0ce8b5ea9b62eb0))
* **wear:** associate Glance widget services ([#522](https://github.com/yschimke/homeassistant-remotecompose/issues/522)) ([20c9743](https://github.com/yschimke/homeassistant-remotecompose/commit/20c974359124faad96fa0c03a6ffe4fb9ae64f1e))
* **wear:** render previews through the embedded player, not the View one ([#627](https://github.com/yschimke/homeassistant-remotecompose/issues/627)) ([e3fa605](https://github.com/yschimke/homeassistant-remotecompose/commit/e3fa605827a9dc4c93871a456467411861dae5f3))

## [0.1.37](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.36...v0.1.37) (2026-06-03)


### Features

* **history:** add axed line chart to card history detail ([#398](https://github.com/yschimke/homeassistant-remotecompose/issues/398)) ([f4e6222](https://github.com/yschimke/homeassistant-remotecompose/commit/f4e622264eb56c9df60fc9b560b8a6cdd41e67f7))

## [0.1.36](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.35...v0.1.36) (2026-06-02)


### Features

* **cards:** keep all cards live over data updates ([#388](https://github.com/yschimke/homeassistant-remotecompose/issues/388)) ([58b4127](https://github.com/yschimke/homeassistant-remotecompose/commit/58b41274c2791bf0acaa945a0ec3a2af839b7177))


### Bug Fixes

* **dashboard:** render and smoothly resize the widget preview ([#393](https://github.com/yschimke/homeassistant-remotecompose/issues/393)) ([a45f4e7](https://github.com/yschimke/homeassistant-remotecompose/commit/a45f4e71f68d9c037a7614d7efac1772a3843fbf))
* **rc:** don't crash the host screen when a constrained capture profile rejects a card ([#391](https://github.com/yschimke/homeassistant-remotecompose/issues/391)) ([d132e96](https://github.com/yschimke/homeassistant-remotecompose/commit/d132e965dd59c2414cd5641bbc8744335c05dafe))
* **rc:** downscale fetched bitmaps to the slot ceiling so camera frames render ([#395](https://github.com/yschimke/homeassistant-remotecompose/issues/395)) ([2c0b017](https://github.com/yschimke/homeassistant-remotecompose/commit/2c0b01763228a9185e806c32ec4c24fb54408111))

## [0.1.35](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.34...v0.1.35) (2026-06-02)


### Features

* **cards:** adaptive Picture + Bulk widget layouts ([#356](https://github.com/yschimke/homeassistant-remotecompose/issues/356)) ([#381](https://github.com/yschimke/homeassistant-remotecompose/issues/381)) ([61727dc](https://github.com/yschimke/homeassistant-remotecompose/commit/61727dcd24aa51e290f46c2a14b8e24a4f327a59))


### Bug Fixes

* **app:** strip AdServices ad-id permissions to match Play declaration ([#383](https://github.com/yschimke/homeassistant-remotecompose/issues/383)) ([a39bb57](https://github.com/yschimke/homeassistant-remotecompose/commit/a39bb57c4dda963e7c5e417aad9d4a92a3a52b04))

## [0.1.34](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.33...v0.1.34) (2026-06-02)


### Features

* **button:** icon-only tier + fix name clipping on widget cells ([#376](https://github.com/yschimke/homeassistant-remotecompose/issues/376)) ([5ad76d0](https://github.com/yschimke/homeassistant-remotecompose/commit/5ad76d0c37220ee7101aafdf8e55271e436f8b32)), closes [#352](https://github.com/yschimke/homeassistant-remotecompose/issues/352)
* **rc-converter:** icon+state Fixed-mode ladder for tile/entity/sensor/statistic ([#375](https://github.com/yschimke/homeassistant-remotecompose/issues/375)) ([567b4d4](https://github.com/yschimke/homeassistant-remotecompose/commit/567b4d4969ffb067c55ae83e1339fc7b8df97dc5)), closes [#351](https://github.com/yschimke/homeassistant-remotecompose/issues/351)
* **widgets:** add Wide↔Full ladders to the hero+supporting-detail family ([#377](https://github.com/yschimke/homeassistant-remotecompose/issues/377)) ([7519e5a](https://github.com/yschimke/homeassistant-remotecompose/commit/7519e5a3ea414c01157e0102cb4a3c68f020ce82))


### Bug Fixes

* **gauge:** unblock and unify the arc-dial family ([#353](https://github.com/yschimke/homeassistant-remotecompose/issues/353)) ([#379](https://github.com/yschimke/homeassistant-remotecompose/issues/379)) ([372dd47](https://github.com/yschimke/homeassistant-remotecompose/commit/372dd47d25e7f40d9f87c67a4bb7882750011cfa))
* **widget:** grow multi-entity strip into a grid that fills the cell ([#378](https://github.com/yschimke/homeassistant-remotecompose/issues/378)) ([5e4d529](https://github.com/yschimke/homeassistant-remotecompose/commit/5e4d5297e476ed4a9803a5c400c190d2fe97e967)), closes [#354](https://github.com/yschimke/homeassistant-remotecompose/issues/354)

## [0.1.33](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.32...v0.1.33) (2026-06-01)


### Bug Fixes

* **deps:** update dependency com.google.firebase:firebase-crashlytics-gradle to v3.0.7 ([#368](https://github.com/yschimke/homeassistant-remotecompose/issues/368)) ([ae419d1](https://github.com/yschimke/homeassistant-remotecompose/commit/ae419d16b4798d589e0e01451f6d6cf8c7e651a9))
* **deps:** update dependency ee.schimke.composeai:preview-annotations to v0.12.1 ([#369](https://github.com/yschimke/homeassistant-remotecompose/issues/369)) ([e98092a](https://github.com/yschimke/homeassistant-remotecompose/commit/e98092a8924f7d15bf50757ca50a9ebdbed3d8e7))

## [0.1.32](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.31...v0.1.32) (2026-05-31)


### Features

* **dashboard:** make history-screen preview resizable to launcher sizes ([#364](https://github.com/yschimke/homeassistant-remotecompose/issues/364)) ([d541c1d](https://github.com/yschimke/homeassistant-remotecompose/commit/d541c1d9320e128643e7fc015e2774e5c05f445a))


### Bug Fixes

* **widget:** reconcile install slots with the launcher's widget set ([#362](https://github.com/yschimke/homeassistant-remotecompose/issues/362)) ([e28b697](https://github.com/yschimke/homeassistant-remotecompose/commit/e28b697f3493acc3072a8d9d84d79121d13b7569))

## [0.1.31](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.30...v0.1.31) (2026-05-30)


### Bug Fixes

* **release:** unblock R8 minify and Play publish in the release job ([#360](https://github.com/yschimke/homeassistant-remotecompose/issues/360)) ([8c6132e](https://github.com/yschimke/homeassistant-remotecompose/commit/8c6132edf67b55103330f95d7c0eb410e6fcf929))

## [0.1.30](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.29...v0.1.30) (2026-05-30)


### Bug Fixes

* **release:** add -dontwarn rules for androidx.window OEM extensions ([#358](https://github.com/yschimke/homeassistant-remotecompose/issues/358)) ([2959ed1](https://github.com/yschimke/homeassistant-remotecompose/commit/2959ed19e1742f6ad091fb4767af54be1b5751e2))

## [0.1.29](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.28...v0.1.29) (2026-05-30)


### Bug Fixes

* **widget:** fill the launcher cell instead of wrapping to content ([#347](https://github.com/yschimke/homeassistant-remotecompose/issues/347)) ([99ce743](https://github.com/yschimke/homeassistant-remotecompose/commit/99ce7439d17bfc979ed03062ddb75aa9efa4b410))

## [0.1.28](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.27...v0.1.28) (2026-05-30)


### Features

* add Firebase Analytics alongside Crashlytics ([#342](https://github.com/yschimke/homeassistant-remotecompose/issues/342)) ([c8218bd](https://github.com/yschimke/homeassistant-remotecompose/commit/c8218bd94af29ba2ff8b829282ece2609595eb4b))
* capture crashes via LogStore sink and optional Crashlytics ([#330](https://github.com/yschimke/homeassistant-remotecompose/issues/330)) ([ae026c2](https://github.com/yschimke/homeassistant-remotecompose/commit/ae026c20d07168e1c26a3562f57c27cf71154d5f))
* forward non-fatal coroutine crashes to Crashlytics ([#333](https://github.com/yschimke/homeassistant-remotecompose/issues/333)) ([cc2d6fa](https://github.com/yschimke/homeassistant-remotecompose/commit/cc2d6fababa61eebc48fbbf4d9ca0527e35ffc1f))
* **markdown:** render links and badge images inline ([#331](https://github.com/yschimke/homeassistant-remotecompose/issues/331)) ([e952891](https://github.com/yschimke/homeassistant-remotecompose/commit/e95289182ceee48fbcfe177254c10ad7c2029a49))


### Bug Fixes

* **cards:** stop long names overrunning the summary in graph rows ([#329](https://github.com/yschimke/homeassistant-remotecompose/issues/329)) ([582108f](https://github.com/yschimke/homeassistant-remotecompose/commit/582108fa5012f048a7c180841438e4e0c4ea5d4b))
* **connection:** stop a stale receive loop clobbering a replacement socket ([#343](https://github.com/yschimke/homeassistant-remotecompose/issues/343)) ([93c7b41](https://github.com/yschimke/homeassistant-remotecompose/commit/93c7b41d76836a10e9be14372afa3d2d7263738f))
* **dashboard:** isolate per-dashboard and per-card state with key() ([#336](https://github.com/yschimke/homeassistant-remotecompose/issues/336)) ([7fc5be7](https://github.com/yschimke/homeassistant-remotecompose/commit/7fc5be70b78d13d8447c8ffb3485e091f46e2acf))
* **wear:** drop title overlay from widget previews ([#345](https://github.com/yschimke/homeassistant-remotecompose/issues/345)) ([f72149d](https://github.com/yschimke/homeassistant-remotecompose/commit/f72149d6f63700e05f4d741b7d3b04dff32d245a))

## [0.1.27](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.26...v0.1.27) (2026-05-29)


### Features

* **markdown:** render Jinja templates via HA server-side templating ([#327](https://github.com/yschimke/homeassistant-remotecompose/issues/327)) ([5ac4942](https://github.com/yschimke/homeassistant-remotecompose/commit/5ac4942878c94e9b303f5c45573b970caded26bb))
* **wear:** add per-card slot widget previews; suppress card chrome inside wear widgets ([#303](https://github.com/yschimke/homeassistant-remotecompose/issues/303)) ([f1a2bd8](https://github.com/yschimke/homeassistant-remotecompose/commit/f1a2bd8d4f5f4cbde3f0956cb3661f10b79ce62d))
* **wear:** hide large slot for low-data card types ([#304](https://github.com/yschimke/homeassistant-remotecompose/issues/304)) ([a1b679d](https://github.com/yschimke/homeassistant-remotecompose/commit/a1b679dd653f39fed613eeffd6b6683fa5b95014))


### Bug Fixes

* **deps:** align with remote-compose alpha11 API changes ([#322](https://github.com/yschimke/homeassistant-remotecompose/issues/322)) ([03c3027](https://github.com/yschimke/homeassistant-remotecompose/commit/03c3027a5f6163b080e4fd3908ded0ce878bc91c))
* **deps:** update androidx-wear-tv to v1.6.2 ([#313](https://github.com/yschimke/homeassistant-remotecompose/issues/313)) ([bdef581](https://github.com/yschimke/homeassistant-remotecompose/commit/bdef5813bb158ff875f066984f95c42b79e2d5d2))
* **deps:** update dependency androidx.compose:compose-bom to v2026.05.01 ([#314](https://github.com/yschimke/homeassistant-remotecompose/issues/314)) ([0630f5e](https://github.com/yschimke/homeassistant-remotecompose/commit/0630f5e453fda50269fb179711c7341561c09e86))
* **deps:** update dependency androidx.navigation3:navigation3-runtime to v1.2.0-alpha03 ([#315](https://github.com/yschimke/homeassistant-remotecompose/issues/315)) ([1b5ad9c](https://github.com/yschimke/homeassistant-remotecompose/commit/1b5ad9ca0b66567c71f75995c0d195025d09ae5f))
* **deps:** update dependency androidx.navigation3:navigation3-ui to v1.2.0-alpha03 ([#316](https://github.com/yschimke/homeassistant-remotecompose/issues/316)) ([5a17e9a](https://github.com/yschimke/homeassistant-remotecompose/commit/5a17e9aa555c6b5cfb4aca11cce20a618fdf51bc))
* **deps:** update dependency tech.units:indriya to v2.2.4 ([#301](https://github.com/yschimke/homeassistant-remotecompose/issues/301)) ([4f9b128](https://github.com/yschimke/homeassistant-remotecompose/commit/4f9b12890c8bee85de420291424e629b4e664406))
* **deps:** update glance.wear to v1.0.0-alpha10 ([#317](https://github.com/yschimke/homeassistant-remotecompose/issues/317)) ([c544b77](https://github.com/yschimke/homeassistant-remotecompose/commit/c544b77d141926342fdab05e53e228b55feee622))
* **deps:** update mockserver to v6 ([#320](https://github.com/yschimke/homeassistant-remotecompose/issues/320)) ([b4d7a0a](https://github.com/yschimke/homeassistant-remotecompose/commit/b4d7a0a5687f3a56ca368957a2682aab4f7f1e98))
* **deps:** update remote-compose ([#318](https://github.com/yschimke/homeassistant-remotecompose/issues/318)) ([fe85d87](https://github.com/yschimke/homeassistant-remotecompose/commit/fe85d871786d89de157bd55aaca7a485857e9304))
* **wear:** non-flow fallback for glance / grid in Wear slots ([#308](https://github.com/yschimke/homeassistant-remotecompose/issues/308)) ([82e494e](https://github.com/yschimke/homeassistant-remotecompose/commit/82e494e4f4bf27653c8145a11c1329e12929e842))

## [0.1.26](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.25...v0.1.26) (2026-05-17)


### Features

* **auth:** register install with HA mobile_app integration ([#294](https://github.com/yschimke/homeassistant-remotecompose/issues/294)) ([01b9203](https://github.com/yschimke/homeassistant-remotecompose/commit/01b920358053d71036bdaed98feaf0c21a636f50))
* **auth:** register install with HA mobile_app integration after OAuth ([#295](https://github.com/yschimke/homeassistant-remotecompose/issues/295)) ([2a7d0dd](https://github.com/yschimke/homeassistant-remotecompose/commit/2a7d0dd6096820ca4c118816ed78d30b9dc54bdd))
* **auth:** register install with HA mobile_app integration after OAuth ([#296](https://github.com/yschimke/homeassistant-remotecompose/issues/296)) ([fe9ca5a](https://github.com/yschimke/homeassistant-remotecompose/commit/fe9ca5ae1a030bce0819baf01ec33f8b6072c90a))
* **dashboard:** pick custom + built-in dashboards during signin ([#292](https://github.com/yschimke/homeassistant-remotecompose/issues/292)) ([3f54956](https://github.com/yschimke/homeassistant-remotecompose/commit/3f54956b23e57fb69ba38f447a0bdeec093ef098))
* **notifications:** surface HA persistent notifications via WebSocket ([#297](https://github.com/yschimke/homeassistant-remotecompose/issues/297)) ([a8676b6](https://github.com/yschimke/homeassistant-remotecompose/commit/a8676b6e2a02d13a361d426c627acecd0f539291))


### Bug Fixes

* **wearsync:** disable cleanly when Wearable API is unavailable ([#291](https://github.com/yschimke/homeassistant-remotecompose/issues/291)) ([0e61aed](https://github.com/yschimke/homeassistant-remotecompose/commit/0e61aed85bbad40d8196b3ddaefd09488d8ac3c9))

## [0.1.25](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.24...v0.1.25) (2026-05-17)


### Features

* **app:** add hidden logs view for WS data, connection events, local actions ([#285](https://github.com/yschimke/homeassistant-remotecompose/issues/285)) ([32ccc56](https://github.com/yschimke/homeassistant-remotecompose/commit/32ccc5618733b3082053fb93abba69856aea51c7))
* **auth:** route token refresh through OkHttp engine ([#290](https://github.com/yschimke/homeassistant-remotecompose/issues/290)) ([3b8aea9](https://github.com/yschimke/homeassistant-remotecompose/commit/3b8aea962cd48a283f0dfe0a2dc98ff0a0536d41))
* **dashboard:** add Read/Write chip next to the connection chip ([#286](https://github.com/yschimke/homeassistant-remotecompose/issues/286)) ([f99805a](https://github.com/yschimke/homeassistant-remotecompose/commit/f99805a38f36bc46bc73d1d8a6ef2c7b0fe6bc60))
* **discovery:** mDNS scan in Discovery screen with click-to-pick ([#289](https://github.com/yschimke/homeassistant-remotecompose/issues/289)) ([91c0993](https://github.com/yschimke/homeassistant-remotecompose/commit/91c09931e7b066085f65e519bcf48849d39721a4))
* **logs:** persist log buffer via Proto DataStore ([#288](https://github.com/yschimke/homeassistant-remotecompose/issues/288)) ([808edc2](https://github.com/yschimke/homeassistant-remotecompose/commit/808edc2b2c4ca1baf214c810ba577ebdb46b655a))

## [0.1.24](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.23...v0.1.24) (2026-05-16)


### Features

* **app:** land on last-viewed dashboard at home, not the picker ([#275](https://github.com/yschimke/homeassistant-remotecompose/issues/275)) ([43406bc](https://github.com/yschimke/homeassistant-remotecompose/commit/43406bcb0bbc96a88787e10b0cbd4749ad992cdd))


### Bug Fixes

* **deps:** update ktor to v3.5.0 ([#283](https://github.com/yschimke/homeassistant-remotecompose/issues/283)) ([92f2d2a](https://github.com/yschimke/homeassistant-remotecompose/commit/92f2d2ac62e2892b73e1a0b55f2323082c5838f2))
* **image:** picture-entity app/widget strategy + workaround upstream 1×1 default ([#278](https://github.com/yschimke/homeassistant-remotecompose/issues/278)) ([d0663c5](https://github.com/yschimke/homeassistant-remotecompose/commit/d0663c5e9438a9fb3db994bc2fc8c80edebe6cd8))

## [0.1.23](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.22...v0.1.23) (2026-05-16)


### Features

* **app:** retry HA connection while resumed and on tap of status pill ([#269](https://github.com/yschimke/homeassistant-remotecompose/issues/269)) ([14cb90e](https://github.com/yschimke/homeassistant-remotecompose/commit/14cb90ef276d8a89be0759dba1969202e05b0071))
* **auth:** upgrade cache-only session via refresh token on cold start ([#270](https://github.com/yschimke/homeassistant-remotecompose/issues/270)) ([744b355](https://github.com/yschimke/homeassistant-remotecompose/commit/744b355db048a0bc0931d1a360d9b9125479b734))
* **image:** refresh picture-entity bitmaps without re-capturing the doc ([#267](https://github.com/yschimke/homeassistant-remotecompose/issues/267)) ([3706f4c](https://github.com/yschimke/homeassistant-remotecompose/commit/3706f4c5a50553952f7b27293ca25ebe94fa519b)), closes [#264](https://github.com/yschimke/homeassistant-remotecompose/issues/264)


### Bug Fixes

* **image:** resolve relative entity_picture paths against baseUrl ([#265](https://github.com/yschimke/homeassistant-remotecompose/issues/265)) ([fa2d135](https://github.com/yschimke/homeassistant-remotecompose/commit/fa2d1350a93eb6d01ec9f0f8a086ef09025271f9)), closes [#264](https://github.com/yschimke/homeassistant-remotecompose/issues/264)
* **wearsync:** stop logging cancellation + wait for session connect ([#273](https://github.com/yschimke/homeassistant-remotecompose/issues/273)) ([ca6b2b6](https://github.com/yschimke/homeassistant-remotecompose/commit/ca6b2b61741221c17415e56094f91ac856544c9c))
* **ws:** clear dead HA socket and bridge state into reconnect ([#272](https://github.com/yschimke/homeassistant-remotecompose/issues/272)) ([30e42d2](https://github.com/yschimke/homeassistant-remotecompose/commit/30e42d21a271a9b303225da49896c932756cfa32))

## [0.1.22](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.21...v0.1.22) (2026-05-15)


### Features

* **discovery:** default login host to http://homeassistant:8123 ([#262](https://github.com/yschimke/homeassistant-remotecompose/issues/262)) ([314a012](https://github.com/yschimke/homeassistant-remotecompose/commit/314a01231275b0e1198de4cd6142295a2c173cf3))
* **discovery:** request ACCESS_LOCAL_NETWORK before login for LAN hosts ([#263](https://github.com/yschimke/homeassistant-remotecompose/issues/263)) ([5e333d0](https://github.com/yschimke/homeassistant-remotecompose/commit/5e333d0912e3e9c43088d38036e9e0203488d916))
* **wear:** wrap slot widget previews in simulated watch face ([#260](https://github.com/yschimke/homeassistant-remotecompose/issues/260)) ([8007712](https://github.com/yschimke/homeassistant-remotecompose/commit/8007712ee61fbe0722bebadbe92130b72e63b9db))

## [0.1.21](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.20...v0.1.21) (2026-05-12)


### Features

* **widget:** adaptive fixed-mode ladder for thermostat/humidifier/weather ([#252](https://github.com/yschimke/homeassistant-remotecompose/issues/252)) ([a9ccac9](https://github.com/yschimke/homeassistant-remotecompose/commit/a9ccac903741ee61776232adc2e4377e8787cd10))


### Bug Fixes

* **widget:** show full text in arc/weather wide variants + before/after ([#254](https://github.com/yschimke/homeassistant-remotecompose/issues/254)) ([d5954ef](https://github.com/yschimke/homeassistant-remotecompose/commit/d5954efc2cfa9139934519d48e7f1430cea2fbd9))

## [0.1.20](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.19...v0.1.20) (2026-05-12)


### Bug Fixes

* **gauge:** adaptive fixed-mode ladder with box-overlay backdrop ([#251](https://github.com/yschimke/homeassistant-remotecompose/issues/251)) ([67a1af3](https://github.com/yschimke/homeassistant-remotecompose/commit/67a1af37adae54c037e6af1b61295db0550f8f7c))
* **widget:** drop launcher minimum size ([#248](https://github.com/yschimke/homeassistant-remotecompose/issues/248)) ([c227fed](https://github.com/yschimke/homeassistant-remotecompose/commit/c227fed9a386df485bfd59b42701be6aa19c3425))

## [0.1.19](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.18...v0.1.19) (2026-05-12)


### Bug Fixes

* pass callback to RemoteComposeWriterAndroid in widgetsProfile ([#245](https://github.com/yschimke/homeassistant-remotecompose/issues/245)) ([3c7e82e](https://github.com/yschimke/homeassistant-remotecompose/commit/3c7e82e790cc0223fd56634cefc4177727880045))
* **previews:** wire wear sync through Metro so PreviewAppRoot renders ([#244](https://github.com/yschimke/homeassistant-remotecompose/issues/244)) ([46cd279](https://github.com/yschimke/homeassistant-remotecompose/commit/46cd279e02bb3cb6ef975df1bf6525e774a0edc6))
* remove empty app root preview from render set ([#246](https://github.com/yschimke/homeassistant-remotecompose/issues/246)) ([b3102ba](https://github.com/yschimke/homeassistant-remotecompose/commit/b3102ba969b6d7651f33a8319a9a05feea84bad2))
* treat heading cards as section headers ([#241](https://github.com/yschimke/homeassistant-remotecompose/issues/241)) ([a2d00cc](https://github.com/yschimke/homeassistant-remotecompose/commit/a2d00ccdea64d1040f8c6136e83fe5d0c5d0673f))
* widen widgetsProfile to PROFILE_WIDGETS or PROFILE_EXPERIMENTAL ([#243](https://github.com/yschimke/homeassistant-remotecompose/issues/243)) ([9472e0f](https://github.com/yschimke/homeassistant-remotecompose/commit/9472e0f35e81592dd19c99b3b7c891d70fcda764))

## [0.1.18](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.17...v0.1.18) (2026-05-10)


### Features

* experimental variant and scoped monitoring service ([#234](https://github.com/yschimke/homeassistant-remotecompose/issues/234)) ([91cad05](https://github.com/yschimke/homeassistant-remotecompose/commit/91cad05e6039ed7129103b96ff9291edc759329a))


### Bug Fixes

* failing build ([#231](https://github.com/yschimke/homeassistant-remotecompose/issues/231)) ([2bd96c6](https://github.com/yschimke/homeassistant-remotecompose/commit/2bd96c66fd75c507044585307bc71ca18883d996))
* markdown ([#233](https://github.com/yschimke/homeassistant-remotecompose/issues/233)) ([25a9838](https://github.com/yschimke/homeassistant-remotecompose/commit/25a98381637abcd2d97c804c69d05b35ed5ed706))

## [0.1.17](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.16...v0.1.17) (2026-05-10)


### Bug Fixes

* show live connection status in dashboard top bar ([#219](https://github.com/yschimke/homeassistant-remotecompose/issues/219)) ([13f4b47](https://github.com/yschimke/homeassistant-remotecompose/commit/13f4b479b9d2b000b0dc7e36810fb31f2b09aed2))

## [0.1.16](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.15...v0.1.16) (2026-05-10)


### Features

* add wear preview wrapper with size-specific slot previews ([#220](https://github.com/yschimke/homeassistant-remotecompose/issues/220)) ([c540ecc](https://github.com/yschimke/homeassistant-remotecompose/commit/c540eccefa70cba7f2d1f96dbd1fcd421a7e92a9))


### Bug Fixes

* detect landscape via configuration orientation for section columns ([#216](https://github.com/yschimke/homeassistant-remotecompose/issues/216)) ([9173991](https://github.com/yschimke/homeassistant-remotecompose/commit/91739916f1797b8fbf521dc41b081df823281c99))

## [0.1.15](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.14...v0.1.15) (2026-05-09)


### Bug Fixes

* centralize Play Publisher plugin classpath ([#207](https://github.com/yschimke/homeassistant-remotecompose/issues/207)) ([3ec3ed9](https://github.com/yschimke/homeassistant-remotecompose/commit/3ec3ed95d551ff1c38d9d2f04998a785380d5991))

## [0.1.14](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.13...v0.1.14) (2026-05-09)


### Features

* add themed previews for secondary screens ([#206](https://github.com/yschimke/homeassistant-remotecompose/issues/206)) ([62063c9](https://github.com/yschimke/homeassistant-remotecompose/commit/62063c9459b338d46b93d1c4e7b3f5e5b1123cef))


### Bug Fixes

* align discovery/login surfaces with app theme ([#202](https://github.com/yschimke/homeassistant-remotecompose/issues/202)) ([6d5efb8](https://github.com/yschimke/homeassistant-remotecompose/commit/6d5efb8d69d44440da9f160bfc9336b259043024))
* wire Coil bitmap loader in app card players ([#204](https://github.com/yschimke/homeassistant-remotecompose/issues/204)) ([c4629f3](https://github.com/yschimke/homeassistant-remotecompose/commit/c4629f3eff5bde49c861156b4da071dcec735662))

## [0.1.13](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.12...v0.1.13) (2026-05-09)


### Features

* split climate dashboard section at live view ([#199](https://github.com/yschimke/homeassistant-remotecompose/issues/199)) ([b16c1dc](https://github.com/yschimke/homeassistant-remotecompose/commit/b16c1dc956086883bf7b4678b18f5f33588cffce))


### Bug Fixes

* align wear application id with mobile package ([#198](https://github.com/yschimke/homeassistant-remotecompose/issues/198)) ([9a50217](https://github.com/yschimke/homeassistant-remotecompose/commit/9a5021712fd49280505e7eea247be9258a040f92))
* keep first card when synthetic heading is hidden ([#197](https://github.com/yschimke/homeassistant-remotecompose/issues/197)) ([691bf61](https://github.com/yschimke/homeassistant-remotecompose/commit/691bf614bfeed828d73e381bc1f779a982e4145c))
* preserve integer gauge values in state formatting ([#194](https://github.com/yschimke/homeassistant-remotecompose/issues/194)) ([49aaf1a](https://github.com/yschimke/homeassistant-remotecompose/commit/49aaf1abde1c9d0ad3c373600b8c87f9420ffdae))

## [0.1.12](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.11...v0.1.12) (2026-05-09)


### Bug Fixes

* escape markdown template regex ([#191](https://github.com/yschimke/homeassistant-remotecompose/issues/191)) ([7b9ebed](https://github.com/yschimke/homeassistant-remotecompose/commit/7b9ebeddd15fb40d12758564be1d5fd3144ef724))

## [0.1.11](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.10...v0.1.11) (2026-05-09)


### Features

* add responsive card previews and adaptive title sizing ([#184](https://github.com/yschimke/homeassistant-remotecompose/issues/184)) ([7d4e06c](https://github.com/yschimke/homeassistant-remotecompose/commit/7d4e06c1d0cb7a405cd6b3cdce78734774d5a70a))
* **camera:** render picture-entity images with demo frame ticks ([#181](https://github.com/yschimke/homeassistant-remotecompose/issues/181)) ([b017b1d](https://github.com/yschimke/homeassistant-remotecompose/commit/b017b1d4df56582b0fc59eda3d0a637fe99ff3dc))


### Bug Fixes

* align launcher widget capture size with host bounds ([#179](https://github.com/yschimke/homeassistant-remotecompose/issues/179)) ([5e09a1a](https://github.com/yschimke/homeassistant-remotecompose/commit/5e09a1ad3696ccf1432aad11bd3a05d0b414c3c9))
* bind markdown template states as RemoteStrings ([#183](https://github.com/yschimke/homeassistant-remotecompose/issues/183)) ([525ffcc](https://github.com/yschimke/homeassistant-remotecompose/commit/525ffcca5a0162d7bcc086387244cb5f8198e595))
* clamp adaptive player size ([#189](https://github.com/yschimke/homeassistant-remotecompose/issues/189)) ([299ad08](https://github.com/yschimke/homeassistant-remotecompose/commit/299ad08c4abad4472b1d4a553751de39f34d854a))
* handle literal masked decimal suffix in HA states ([#175](https://github.com/yschimke/homeassistant-remotecompose/issues/175)) ([aa387d6](https://github.com/yschimke/homeassistant-remotecompose/commit/aa387d645c658be68e2c01bac85b1e3f0c39aaab))
* make collapsed mode work for untitled sections ([#178](https://github.com/yschimke/homeassistant-remotecompose/issues/178)) ([a89f375](https://github.com/yschimke/homeassistant-remotecompose/commit/a89f375bf45349daad2d430ac2998216719d787a))
* prevent gauge arc warping on wide cards ([#174](https://github.com/yschimke/homeassistant-remotecompose/issues/174)) ([a68066a](https://github.com/yschimke/homeassistant-remotecompose/commit/a68066ac1aa70167e939b047e77223e2ba93f9a8))
* prevent settings demo toggle text clipping ([#177](https://github.com/yschimke/homeassistant-remotecompose/issues/177)) ([2d95ab2](https://github.com/yschimke/homeassistant-remotecompose/commit/2d95ab26f2f7def246db1cfc4b8d25c480881d0f))
* render dashboard previews ([#188](https://github.com/yschimke/homeassistant-remotecompose/issues/188)) ([d7ba78b](https://github.com/yschimke/homeassistant-remotecompose/commit/d7ba78b15f4eac27ab5fdedb81ca2ca6a46c9e80))
* restore lintDebug build ([#186](https://github.com/yschimke/homeassistant-remotecompose/issues/186)) ([ea1cce1](https://github.com/yschimke/homeassistant-remotecompose/commit/ea1cce17ae44fffa4c977e8ce87a7cc1db9eccc6))
* sanitize wear preview name ([#190](https://github.com/yschimke/homeassistant-remotecompose/issues/190)) ([ccb8f5d](https://github.com/yschimke/homeassistant-remotecompose/commit/ccb8f5df300c07ac60a9143d2a2962497c791253))
* suppress restricted api lint in wear widget preview provider ([#182](https://github.com/yschimke/homeassistant-remotecompose/issues/182)) ([9317c71](https://github.com/yschimke/homeassistant-remotecompose/commit/9317c717a6c4a8d3c7584c3e8323798cdafc5c1e))
* use named argument for markdown heading level ([#185](https://github.com/yschimke/homeassistant-remotecompose/issues/185)) ([423b0d9](https://github.com/yschimke/homeassistant-remotecompose/commit/423b0d9a7d7013c3a3924f5881a24f3a24408167))
* use two section columns for phone landscape ([#180](https://github.com/yschimke/homeassistant-remotecompose/issues/180)) ([02b3286](https://github.com/yschimke/homeassistant-remotecompose/commit/02b328637ad4a6dbcc1e80d6edc60bb308e6cb3d))
* **wear:** skip lint checks for generated preview stubs ([#164](https://github.com/yschimke/homeassistant-remotecompose/issues/164)) ([2eee3ee](https://github.com/yschimke/homeassistant-remotecompose/commit/2eee3eed81a01faf19ab7c93e9325971f91e2eea))

## [0.1.10](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.9...v0.1.10) (2026-05-09)


### Features

* **wear:** pin model + Wear nav rework + Glance Wear slot widgets ([#159](https://github.com/yschimke/homeassistant-remotecompose/issues/159)) ([48fd022](https://github.com/yschimke/homeassistant-remotecompose/commit/48fd0224841015effaba3932a8ef876ab5083361))


### Bug Fixes

* **deps:** update kotlinx ([#163](https://github.com/yschimke/homeassistant-remotecompose/issues/163)) ([fa20c1d](https://github.com/yschimke/homeassistant-remotecompose/commit/fa20c1de61f5fc928b260dfc0b532420ea1d2d8b))

## [0.1.9](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.8...v0.1.9) (2026-05-09)


### Features

* debug-borders + sizing experiment, width-adaptive matrix, alpha010 wrap-h repro ([#154](https://github.com/yschimke/homeassistant-remotecompose/issues/154)) ([7b21583](https://github.com/yschimke/homeassistant-remotecompose/commit/7b2158324f2e5d7d414777d72caf9e695691a768))
* **wearsync:** add proto schema for pinned sections and widget slots ([#157](https://github.com/yschimke/homeassistant-remotecompose/issues/157)) ([1bfd937](https://github.com/yschimke/homeassistant-remotecompose/commit/1bfd93720a47bed4814c9acef579de4236953a8e))

## [0.1.8](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.7...v0.1.8) (2026-05-08)


### Features

* **dashboard:** add collapsed-mode setting for long single-column dashboards ([#151](https://github.com/yschimke/homeassistant-remotecompose/issues/151)) ([e8356d0](https://github.com/yschimke/homeassistant-remotecompose/commit/e8356d019fd394732818e11bb75b70e0155166fe))

## [0.1.7](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.6...v0.1.7) (2026-05-08)


### Bug Fixes

* **ha-model:** capture full card object as CardConfig.raw ([#148](https://github.com/yschimke/homeassistant-remotecompose/issues/148)) ([53a405c](https://github.com/yschimke/homeassistant-remotecompose/commit/53a405c49497f642a1bec180a984fcd19ae31583))
* **test:** point LongPressInstallTest at the first captured demo board ([#150](https://github.com/yschimke/homeassistant-remotecompose/issues/150)) ([f250fce](https://github.com/yschimke/homeassistant-remotecompose/commit/f250fced466ee6bc6309460d7c1c62e2da23f873))

## [0.1.6](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.5...v0.1.6) (2026-05-08)


### Features

* **app:** register enhanced-shutter card converter ([#146](https://github.com/yschimke/homeassistant-remotecompose/issues/146)) ([f8a4d3b](https://github.com/yschimke/homeassistant-remotecompose/commit/f8a4d3b75a47369db407fc1f56c34ac792f75b82))
* **components:** drive RemoteHaToggleSwitch from a host RemoteBoolean ([#145](https://github.com/yschimke/homeassistant-remotecompose/issues/145)) ([27f9a7c](https://github.com/yschimke/homeassistant-remotecompose/commit/27f9a7c37e2b73d8df20f1be38117dec34f0a3c0))
* **widget:** capture widget docs with the WIDGETS_V6 profile ([#142](https://github.com/yschimke/homeassistant-remotecompose/issues/142)) ([eca81b0](https://github.com/yschimke/homeassistant-remotecompose/commit/eca81b094de3246ca942817a404b28877363058a))
* **widget:** use WIDGETS_V7 profile (document API level 7) ([#147](https://github.com/yschimke/homeassistant-remotecompose/issues/147)) ([46772b7](https://github.com/yschimke/homeassistant-remotecompose/commit/46772b73dbdb7caf11df9a2fbce870629e6c5ac0))


### Bug Fixes

* **theme:** drop vertical padding from section-group surface ([#144](https://github.com/yschimke/homeassistant-remotecompose/issues/144)) ([019a4cc](https://github.com/yschimke/homeassistant-remotecompose/commit/019a4cca3449a46d9226ac037f36a90da85541e9))

## [0.1.5](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.4...v0.1.5) (2026-05-08)


### Features

* **alarm-panel:** route status chrome through RemoteStateLayout(RemoteInt) ([#138](https://github.com/yschimke/homeassistant-remotecompose/issues/138)) ([6d346b2](https://github.com/yschimke/homeassistant-remotecompose/commit/6d346b2af462ce8da3137363f04b36a1e8212bd5))
* **alarm-panel:** wire keypad presses with timing-based code submit ([#140](https://github.com/yschimke/homeassistant-remotecompose/issues/140)) ([b9c94b4](https://github.com/yschimke/homeassistant-remotecompose/commit/b9c94b4415d8784c295cade7a25b2ea0f8848e4d))
* **components:** bind sparkline points to &lt;entityId&gt;.numeric.&lt;index&gt; ([#139](https://github.com/yschimke/homeassistant-remotecompose/issues/139)) ([2c28d54](https://github.com/yschimke/homeassistant-remotecompose/commit/2c28d54dbd6b53c768b908f8620da7d3f6a6c937))


### Bug Fixes

* **rc-converter:** push snapshot updates into running player by named binding ([#136](https://github.com/yschimke/homeassistant-remotecompose/issues/136)) ([f4fdb01](https://github.com/yschimke/homeassistant-remotecompose/commit/f4fdb01a725e3b2f38ec77e212686b67cb5ef0a8)), closes [#122](https://github.com/yschimke/homeassistant-remotecompose/issues/122)

## [0.1.4](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.3...v0.1.4) (2026-05-08)


### Features

* **arc-dial:** draw target-position marker dot on the 270° sweep ([#112](https://github.com/yschimke/homeassistant-remotecompose/issues/112)) ([bd92a3e](https://github.com/yschimke/homeassistant-remotecompose/commit/bd92a3ef1910b2c1a9f8c34e5593478722bffdf7))
* **clock:** bind RemoteTimeDefaults so the clock card ticks live ([#88](https://github.com/yschimke/homeassistant-remotecompose/issues/88)) ([3427890](https://github.com/yschimke/homeassistant-remotecompose/commit/3427890e925848ceba63ec29f71dc890b2718a0f))
* **components:** in-document animations for toggle / gauge / arc dial ([#128](https://github.com/yschimke/homeassistant-remotecompose/issues/128)) ([f67ef39](https://github.com/yschimke/homeassistant-remotecompose/commit/f67ef3922dfe19bb82407febbba00e96aca7ae2b))
* **dashboard:** wire button taps to a dispatcher; demo state animates ([#131](https://github.com/yschimke/homeassistant-remotecompose/issues/131)) ([8f36c4d](https://github.com/yschimke/homeassistant-remotecompose/commit/8f36c4dcd02ded4fc251d840a1f71c197a37f2d3))
* **dashboard:** wire live HA service calls for non-demo sessions ([#132](https://github.com/yschimke/homeassistant-remotecompose/issues/132)) ([14f3d24](https://github.com/yschimke/homeassistant-remotecompose/commit/14f3d24167ea70d022a234c0d98212932bd766bb))
* **demo:** replace synthetic demo with the seven captured dashboards ([#98](https://github.com/yschimke/homeassistant-remotecompose/issues/98)) ([fea40e6](https://github.com/yschimke/homeassistant-remotecompose/commit/fea40e691e1fa740d49424975b1cb8ad83d7a666))
* **previews:** pack sections into N columns on tablet ([#110](https://github.com/yschimke/homeassistant-remotecompose/issues/110)) ([5a8de3a](https://github.com/yschimke/homeassistant-remotecompose/commit/5a8de3a35a5899aee81b0e7a6e5244ffc2027534))
* **previews:** whole-dashboard previews at mobile + tablet widths ([#97](https://github.com/yschimke/homeassistant-remotecompose/issues/97)) ([91e0df9](https://github.com/yschimke/homeassistant-remotecompose/commit/91e0df98f9a6893d324b4a24e56905bf44b5dfb7))
* **rc-components:** basic markdown parser for markdown card ([#133](https://github.com/yschimke/homeassistant-remotecompose/issues/133)) ([894744d](https://github.com/yschimke/homeassistant-remotecompose/commit/894744d99634f2309b41ca567634141ddfae6ecc))
* split named / url image forms; add HaEmbeddedPlayer ([#125](https://github.com/yschimke/homeassistant-remotecompose/issues/125)) ([ff58da9](https://github.com/yschimke/homeassistant-remotecompose/commit/ff58da9b2894177a69d59125bda061a408ac4584))
* **statistics-graph:** bar chart, multi-stat fan-out, stacking ([#115](https://github.com/yschimke/homeassistant-remotecompose/issues/115)) ([b94029a](https://github.com/yschimke/homeassistant-remotecompose/commit/b94029aafb8c611bce03389c60f22227ed2d75d0))
* **theme:** apply M3 surface elevation + section grouping to rich palettes ([#134](https://github.com/yschimke/homeassistant-remotecompose/issues/134)) ([8a061c0](https://github.com/yschimke/homeassistant-remotecompose/commit/8a061c06909f8d35c8519d71e13aa58a6f88a964))
* **todo-list:** wire row taps to todo.update_item ([#111](https://github.com/yschimke/homeassistant-remotecompose/issues/111)) ([f30041d](https://github.com/yschimke/homeassistant-remotecompose/commit/f30041d976750f1b8c626b4b95f8b0082e78e6e3))


### Bug Fixes

* **clock:** live-tick the time_zone / show_seconds variants ([#118](https://github.com/yschimke/homeassistant-remotecompose/issues/118)) ([f48e783](https://github.com/yschimke/homeassistant-remotecompose/commit/f48e783ff3f2fc2f809570af13cc531b0655f469)), closes [#108](https://github.com/yschimke/homeassistant-remotecompose/issues/108)
* **deps:** update dependency androidx.compose:compose-bom to v2026.05.00 ([#94](https://github.com/yschimke/homeassistant-remotecompose/issues/94)) ([b941e0c](https://github.com/yschimke/homeassistant-remotecompose/commit/b941e0c8a2b880a6142f0fe3b798d6960984a4d7))
* **deps:** update dependency androidx.tv:tv-material to v1.1.0 ([#95](https://github.com/yschimke/homeassistant-remotecompose/issues/95)) ([13d5d31](https://github.com/yschimke/homeassistant-remotecompose/commit/13d5d31d76a21445df36d8a339a2e695a5ea1a3a))
* **deps:** update dependency org.hamcrest:hamcrest to v3 ([#96](https://github.com/yschimke/homeassistant-remotecompose/issues/96)) ([6f85ab1](https://github.com/yschimke/homeassistant-remotecompose/commit/6f85ab14f3787637ebbaaded29af8d7f2875401c))
* **deps:** update remote-compose ([#93](https://github.com/yschimke/homeassistant-remotecompose/issues/93)) ([29fe027](https://github.com/yschimke/homeassistant-remotecompose/commit/29fe027beddfbab60fd0739ecf776e7e7f602a68))
* **garage-card:** anchor door to top so it opens upward ([#117](https://github.com/yschimke/homeassistant-remotecompose/issues/117)) ([d5e4546](https://github.com/yschimke/homeassistant-remotecompose/commit/d5e4546bc6900141c7b9c5d6196109e49bab9406))
* **picture-elements:** overlay elements at configured x/y positions ([#114](https://github.com/yschimke/homeassistant-remotecompose/issues/114)) ([3f44bf8](https://github.com/yschimke/homeassistant-remotecompose/commit/3f44bf8cb2c0f12bace5ca2bfcb723142c3e9713)), closes [#105](https://github.com/yschimke/homeassistant-remotecompose/issues/105)
* **previews:** freeze clock card time so preview diffs are stable ([#113](https://github.com/yschimke/homeassistant-remotecompose/issues/113)) ([302b402](https://github.com/yschimke/homeassistant-remotecompose/commit/302b40271296342b4a7bc062d17174582b4fb8d0))
* **rc-image-coil:** handle hardware bitmaps in memory-cache hits ([#127](https://github.com/yschimke/homeassistant-remotecompose/issues/127)) ([709c45c](https://github.com/yschimke/homeassistant-remotecompose/commit/709c45c340ce359b24a13537bfce6d8f10068a3d))
* **rc:** size CachedCardPreview to its slot so cards render ([#129](https://github.com/yschimke/homeassistant-remotecompose/issues/129)) ([2531fba](https://github.com/yschimke/homeassistant-remotecompose/commit/2531fbaac86ad5270552d767c15f72dac81f577b))

## [0.1.3](https://github.com/yschimke/homeassistant-remotecompose/compare/v0.1.2...v0.1.3) (2026-05-07)


### Features

* **bambu:** real progress ring + sensor readouts in print_status card ([#80](https://github.com/yschimke/homeassistant-remotecompose/issues/80)) ([a9c3156](https://github.com/yschimke/homeassistant-remotecompose/commit/a9c3156feaadf5ed1bc5e2892541e36683458095))
* **bambu:** real renderings for ams, spool, print_control cards ([#81](https://github.com/yschimke/homeassistant-remotecompose/issues/81)) ([1438f25](https://github.com/yschimke/homeassistant-remotecompose/commit/1438f2553152f3b4b825233488b40edd880f2386))
* **history-graph:** draw real sparklines via RemoteCanvas ([#79](https://github.com/yschimke/homeassistant-remotecompose/issues/79)) ([da15610](https://github.com/yschimke/homeassistant-remotecompose/commit/da15610fb2dbf88cf83d4692dd39283953652c64))
* implement alarm-panel, media-control, and todo-list cards ([#84](https://github.com/yschimke/homeassistant-remotecompose/issues/84)) ([708e7d1](https://github.com/yschimke/homeassistant-remotecompose/commit/708e7d123f7ec264e5bbc8a0ff369dde633cc7d1))
* implement calendar and area cards ([#85](https://github.com/yschimke/homeassistant-remotecompose/issues/85)) ([fb8b0fc](https://github.com/yschimke/homeassistant-remotecompose/commit/fb8b0fc31a548a9c4780b0320e52abbde6180624))
* implement clock and statistics-graph cards ([#83](https://github.com/yschimke/homeassistant-remotecompose/issues/83)) ([0d4daa9](https://github.com/yschimke/homeassistant-remotecompose/commit/0d4daa9d6e41c025605f25ea5523db20348c1144))
* implement gauge, weather-forecast, picture-entity, logbook cards ([#77](https://github.com/yschimke/homeassistant-remotecompose/issues/77)) ([26ea0bd](https://github.com/yschimke/homeassistant-remotecompose/commit/26ea0bdf1ea5a88dcee9c2212bacace489bedbae))
* implement picture, picture-glance, picture-elements cards ([#86](https://github.com/yschimke/homeassistant-remotecompose/issues/86)) ([9fb8af2](https://github.com/yschimke/homeassistant-remotecompose/commit/9fb8af28e3ebb8a7ee254d2e83136b60fbdf7e65))
* implement statistic, sensor, entity-filter cards ([#87](https://github.com/yschimke/homeassistant-remotecompose/issues/87)) ([28cc8f1](https://github.com/yschimke/homeassistant-remotecompose/commit/28cc8f1495ad2fe71bcd48aadf73759a30a7c009))
* implement thermostat, humidifier, and light cards via shared arc dial ([#82](https://github.com/yschimke/homeassistant-remotecompose/issues/82)) ([22e4000](https://github.com/yschimke/homeassistant-remotecompose/commit/22e40000f323f16433d72fc6eebd20f018ff8909))
* **play:** replace icon and feature-graphic placeholders ([#61](https://github.com/yschimke/homeassistant-remotecompose/issues/61)) ([75c797f](https://github.com/yschimke/homeassistant-remotecompose/commit/75c797f0c97e65775946cad56823701dfdc5af98))
* **play:** replace placeholder screenshots with rendered previews ([#59](https://github.com/yschimke/homeassistant-remotecompose/issues/59)) ([413ba04](https://github.com/yschimke/homeassistant-remotecompose/commit/413ba0419f8afecbfe689bdbb13e2b8ebfc1c63a))
* **play:** replace placeholder screenshots with rendered previews ([#60](https://github.com/yschimke/homeassistant-remotecompose/issues/60)) ([a0976b1](https://github.com/yschimke/homeassistant-remotecompose/commit/a0976b1250bcd5549ef84ade24cd688fdbeefcfd))
* **rc-components-ui:** plain-Compose Tier-2 wrappers around RemoteHa* ([#65](https://github.com/yschimke/homeassistant-remotecompose/issues/65)) ([805e6dd](https://github.com/yschimke/homeassistant-remotecompose/commit/805e6dd235e7fbcad2a5fefdf786b63686b07d38))


### Bug Fixes

* **deps:** update dependency com.google.android.gms:play-services-wearable to v20 ([#73](https://github.com/yschimke/homeassistant-remotecompose/issues/73)) ([8f9aae5](https://github.com/yschimke/homeassistant-remotecompose/commit/8f9aae599373d167e224e9a1b5632dd560f49165))
