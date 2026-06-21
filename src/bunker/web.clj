(ns bunker.web
  "Web module serving the Bunker platform UI dashboard and JSON endpoints.
   Uses Ring, Reitit, Hiccup, and HTMX for dynamic, real-time interactivity."
  (:require [ring.adapter.jetty :as jetty]
            [reitit.ring :as ring]
            [ring.middleware.params :refer [wrap-params]]
            [hiccup.core :refer [html]]
            [bunker.db :as db]
            [bunker.llm :as llm]
            [bunker.verification :as verification]
            [bunker.compliance :as compliance]
            [bunker.notary :as notary]
            [clojure.string :as str]
            [clojure.tools.logging :as log]))

;; ---------------------------------------------------------------------
;; HTML Head & Shell Templates
;; ---------------------------------------------------------------------

(defn html5-response [body-content]
  {:status 200
   :headers {"Content-Type" "text/html; charset=utf-8"}
   :body (html
           [:html {:lang "en"}
            [:head
             [:meta {:charset "utf-8"}]
             [:meta {:name "viewport" :content "width=device-width, initial-scale=1.0"}]
             [:title "Bunker — Maritime Compliance Platform"]
             ;; Google Fonts: Outfit (headings) & Inter (body)
             [:link {:rel "preconnect" :href "https://fonts.googleapis.com"}]
             [:link {:rel "preconnect" :href "https://fonts.gstatic.com" :crossorigin "true"}]
             [:link {:href "https://fonts.googleapis.com/css2?family=Inter:wght@300;400;500;600&family=Outfit:wght@400;500;600;700&family=JetBrains+Mono:wght@400;500&display=swap" :rel "stylesheet"}]
             ;; HTMX
             [:script {:src "https://unpkg.com/htmx.org@1.9.10"}]
             [:style
              "
              :root {
                --bg: #0b0d19;
                --bg-glass: rgba(15, 18, 36, 0.7);
                --border-glass: rgba(255, 255, 255, 0.08);
                --text: #e2e8f0;
                --text-muted: #94a3b8;
                --primary: #6366f1;
                --primary-glow: rgba(99, 102, 241, 0.15);
                --success: #10b981;
                --success-glow: rgba(16, 185, 129, 0.15);
                --danger: #ef4444;
                --danger-glow: rgba(239, 68, 68, 0.15);
                --warning: #f59e0b;
                --purple: #8b5cf6;
                --purple-glow: rgba(139, 92, 246, 0.2);
              }
              
              * {
                box-sizing: border-box;
                margin: 0;
                padding: 0;
              }
              
              body {
                background-color: var(--bg);
                background-image: 
                  radial-gradient(at 10% 20%, rgba(99, 102, 241, 0.05) 0px, transparent 50%),
                  radial-gradient(at 90% 80%, rgba(139, 92, 246, 0.05) 0px, transparent 50%);
                color: var(--text);
                font-family: 'Inter', sans-serif;
                min-height: 100vh;
                line-height: 1.5;
                padding: 40px 20px;
              }
              
              .container {
                max-width: 1400px;
                margin: 0 auto;
              }
              
              header {
                display: flex;
                justify-content: space-between;
                align-items: center;
                margin-bottom: 40px;
                padding-bottom: 20px;
                border-bottom: 1px solid var(--border-glass);
              }
              
              .logo {
                font-family: 'Outfit', sans-serif;
                font-weight: 700;
                font-size: 28px;
                letter-spacing: -0.5px;
                background: linear-gradient(135deg, #a5b4fc, var(--primary));
                -webkit-background-clip: text;
                -webkit-text-fill-color: transparent;
                display: flex;
                align-items: center;
                gap: 10px;
              }
              
              .logo-icon {
                width: 24px;
                height: 24px;
                background: var(--primary);
                border-radius: 6px;
                display: inline-block;
                position: relative;
              }
              
              .logo-icon::after {
                content: '';
                position: absolute;
                top: 4px;
                left: 4px;
                width: 16px;
                height: 16px;
                background: #0b0d19;
                border-radius: 4px;
              }
              
              .logo-sub {
                font-size: 12px;
                color: var(--text-muted);
                font-weight: 400;
                letter-spacing: 1px;
                text-transform: uppercase;
                margin-left: 5px;
              }
              
              .grid {
                display: grid;
                grid-template-columns: 1fr 1fr;
                gap: 30px;
              }
              
              @media (max-width: 1024px) {
                .grid {
                  grid-template-columns: 1fr;
                }
              }
              
              .card {
                background: var(--bg-glass);
                backdrop-filter: blur(12px);
                border: 1px solid var(--border-glass);
                border-radius: 16px;
                padding: 24px;
                box-shadow: 0 8px 32px 0 rgba(0, 0, 0, 0.25);
                position: relative;
                overflow: hidden;
              }
              
              .card-title {
                font-family: 'Outfit', sans-serif;
                font-size: 18px;
                font-weight: 600;
                margin-bottom: 20px;
                display: flex;
                justify-content: space-between;
                align-items: center;
              }
              
              textarea {
                width: 100%;
                height: 120px;
                background: rgba(0, 0, 0, 0.2);
                border: 1px solid var(--border-glass);
                border-radius: 8px;
                color: var(--text);
                font-family: 'Inter', sans-serif;
                font-size: 14px;
                padding: 12px;
                resize: none;
                margin-bottom: 16px;
                outline: none;
                transition: border-color 0.2s;
              }
              
              textarea:focus {
                border-color: var(--primary);
              }
              
              button {
                background: var(--primary);
                color: white;
                border: none;
                border-radius: 8px;
                padding: 12px 24px;
                font-family: 'Outfit', sans-serif;
                font-weight: 500;
                font-size: 14px;
                cursor: pointer;
                transition: all 0.2s;
                display: inline-flex;
                align-items: center;
                gap: 8px;
              }
              
              button:hover {
                opacity: 0.9;
                transform: translateY(-1px);
              }
              
              button.secondary {
                background: rgba(255, 255, 255, 0.05);
                border: 1px solid var(--border-glass);
                color: var(--text);
              }
              
              button.secondary:hover {
                background: rgba(255, 255, 255, 0.1);
              }

              button.action-btn {
                padding: 8px 16px;
                font-size: 12px;
                border-radius: 6px;
              }
              
              .badge {
                display: inline-block;
                padding: 4px 8px;
                border-radius: 4px;
                font-size: 11px;
                font-weight: 600;
                text-transform: uppercase;
                letter-spacing: 0.5px;
              }
              
              .badge-pending { background: rgba(245, 158, 11, 0.15); color: var(--warning); }
              .badge-verified { background: rgba(16, 185, 129, 0.15); color: var(--success); }
              .badge-rejected { background: rgba(239, 68, 68, 0.15); color: var(--danger); }
              .badge-notarized { background: var(--purple-glow); color: var(--purple); }
              
              .scenarios {
                display: flex;
                gap: 10px;
                flex-wrap: wrap;
                margin-bottom: 20px;
              }
              
              .scenario-btn {
                background: rgba(255, 255, 255, 0.03);
                border: 1px solid var(--border-glass);
                border-radius: 6px;
                padding: 6px 12px;
                font-size: 12px;
                color: var(--text-muted);
                cursor: pointer;
                transition: all 0.2s;
              }
              
              .scenario-btn:hover {
                background: rgba(99, 102, 241, 0.1);
                border-color: var(--primary);
                color: var(--text);
              }
              
              .receipt-list {
                display: flex;
                flex-direction: column;
                gap: 12px;
                max-height: 480px;
                overflow-y: auto;
              }
              
              .receipt-item {
                background: rgba(255, 255, 255, 0.02);
                border: 1px solid var(--border-glass);
                border-radius: 8px;
                padding: 16px;
                cursor: pointer;
                transition: all 0.2s;
              }
              
              .receipt-item:hover, .receipt-item.active {
                background: rgba(99, 102, 241, 0.05);
                border-color: rgba(99, 102, 241, 0.4);
              }
              
              .receipt-meta {
                display: flex;
                justify-content: space-between;
                font-size: 12px;
                color: var(--text-muted);
                margin-bottom: 8px;
              }
              
              .vessel-name {
                font-weight: 600;
                font-size: 14px;
                margin-bottom: 4px;
              }
              
              .receipt-spec {
                display: flex;
                gap: 15px;
                font-size: 12px;
                color: var(--text-muted);
              }
              
              .mono {
                font-family: 'JetBrains Mono', monospace;
              }
              
              .verif-grid {
                display: grid;
                grid-template-columns: repeat(2, 1fr);
                gap: 12px;
                margin-bottom: 20px;
              }
              
              .verif-card {
                padding: 12px;
                border-radius: 8px;
                border: 1px solid var(--border-glass);
                background: rgba(0, 0, 0, 0.15);
              }
              
              .verif-card.pass {
                border-color: rgba(16, 185, 129, 0.3);
                background: rgba(16, 185, 129, 0.02);
              }
              
              .verif-card.fail {
                border-color: rgba(239, 68, 68, 0.3);
                background: rgba(239, 68, 68, 0.02);
              }
              
              .verif-status {
                font-size: 11px;
                font-weight: 600;
                text-transform: uppercase;
                display: flex;
                align-items: center;
                gap: 6px;
                margin-top: 4px;
              }
              
              .pass-text { color: var(--success); }
              .fail-text { color: var(--danger); }
              
              .orb-preview {
                background: rgba(0, 0, 0, 0.3);
                border: 1px solid var(--border-glass);
                border-radius: 8px;
                padding: 16px;
                font-family: 'JetBrains Mono', monospace;
                font-size: 12px;
                white-space: pre-wrap;
                color: #cbd5e1;
                margin-bottom: 20px;
                max-height: 240px;
                overflow-y: auto;
              }
              
              .signatures {
                display: flex;
                gap: 20px;
                margin-bottom: 20px;
              }
              
              .sig-box {
                flex: 1;
                border: 1px dashed var(--border-glass);
                border-radius: 8px;
                padding: 15px;
                text-align: center;
                background: rgba(0, 0, 0, 0.1);
              }
              
              .sig-box.signed {
                border-style: solid;
                border-color: rgba(16, 185, 129, 0.3);
                background: rgba(16, 185, 129, 0.02);
              }
              
              .sig-title {
                font-size: 11px;
                text-transform: uppercase;
                color: var(--text-muted);
                letter-spacing: 0.5px;
                margin-bottom: 8px;
              }
              
              .sig-value {
                font-family: 'Outfit', sans-serif;
                font-weight: 500;
                font-size: 14px;
              }
              
              .sig-digital {
                font-family: 'JetBrains Mono', monospace;
                font-size: 10px;
                color: var(--success);
                margin-top: 5px;
                word-break: break-all;
              }
              
              .notary-section {
                border-top: 1px solid var(--border-glass);
                padding-top: 20px;
                margin-top: 20px;
              }
              
              .blockchain-info {
                background: rgba(139, 92, 246, 0.03);
                border: 1px solid rgba(139, 92, 246, 0.2);
                border-radius: 8px;
                padding: 15px;
                font-size: 12px;
              }
              
              .info-row {
                display: flex;
                justify-content: space-between;
                margin-bottom: 6px;
              }
              
              .info-row:last-child {
                margin-bottom: 0;
              }
              
              .info-label {
                color: var(--text-muted);
              }
              
              .info-val {
                font-family: 'JetBrains Mono', monospace;
              }
              
              .empty-state {
                color: var(--text-muted);
                text-align: center;
                padding: 40px 0;
                font-size: 14px;
              }
              
              .nav-btn-group {
                display: flex;
                gap: 10px;
              }
              "
             ]]
            [:body
             [:div.container
              body-content]
             [:script
              ;; Preload receipt scenarios into the textarea
              "
              function loadScenario(type) {
                const scenarios = {
                  valid: 'Chief Engineer reporting: Bunkering completed at Singapore Port today 2026-06-21. Vessel: VALIANT PEGASUS (IMO 9812468). Bunkered 750 MT of VLSFO from barge SB3829A. Density at 15C is 975.4 kg/m3. Sulfur content is 0.42% m/m. Standard receipt signed.',
                  sulfur: 'Chief Engineer log: Received 500 tons of HSFO from barge SB8271C at Singapore anchorage on 2026-06-21. Vessel IMO 9234567. Density 991.0 kg/m3. Sulfur 1.25% m/m.',
                  density: 'Bunkering report for SOVEREIGN ORION (IMO 9456789) on 2026-06-21. Port: Singapore. Fuel: MGO, Quantity: 300 MT. Supplier barge: SB4019J. Density: 910.0 kg/m3. Sulfur: 0.08%.',
                  unknown: 'Vessel MYSTERY STAR bunkered 200 MT of MGO from barge SB9999X. Port: Singapore. Date: 2026-06-21. Density: 845.0 kg/m3, Sulfur: 0.05%.'
                };
                document.getElementById('raw-receipt-text').value = scenarios[type];
              }
              "]]])))

;; ---------------------------------------------------------------------
;; UI Component Templates
;; ---------------------------------------------------------------------

(defn receipts-sidebar [receipts active-id]
  [:div.receipt-list
   (if (empty? receipts)
     [:div.empty-state "No receipts ingested yet."]
     (for [r receipts]
       (let [id (:id r)
             status (:status r)]
         [:div.receipt-item {:class (when (= id active-id) "active")
                             :hx-get (str "/receipt/" id)
                             :hx-target "#details-pane"
                             :hx-swap "innerHTML"}
          [:div.receipt-meta
           [:span.mono (str "#" (subs id 0 8))]
           [:span {:class (str "badge badge-" (str/lower-case status))} status]]
          [:div.vessel-name (:vessel_name (:parsed_json r) "Unknown Vessel")]
          [:div.receipt-spec
           [:span (str (:fuel_type (:parsed_json r)))]
           [:span (str (:quantity_tons (:parsed_json r)) " MT")]
           [:span (:bunker_date (:parsed_json r))]]])))])

(defn details-pane [receipt-id]
  (if-not receipt-id
    [:div.empty-state "Select an ingested receipt from the list to view MPA verification, Oil Record Book logs, and notarize the compliance records."]
    (let [receipt (db/get-receipt receipt-id)
          v (db/get-verification receipt-id)
          c (db/get-compliance receipt-id)]
      [:div
       [:div.card-title
        [:span (str "Compliance Audit for #" (subs receipt-id 0 8))]
        [:span {:class (str "badge badge-" (str/lower-case (:status receipt)))} (:status receipt)]]
       
       ;; Ingress Info
       [:div {:style "margin-bottom: 20px; font-size: 13px;"}
        [:span {:style "color: var(--text-muted);"} "Raw edge input text: "]
        [:span.mono {:style "display:block; padding:8px; background:rgba(0,0,0,0.2); border-radius:6px; margin-top:5px; max-height:80px; overflow-y:auto;"} 
         (:raw_text receipt)]]

       ;; MPA verification grid
       [:div.card-title "MPA SG Rules Verification"
        [:span {:class (str "badge " (if (= (:overall_status v) "PASS") "badge-verified" "badge-rejected"))}
         (or (:overall_status v) "PENDING")]]
       
       [:div.verif-grid
        [:div.verif-card {:class (if (:vessel_valid v) "pass" "fail")}
         [:div {:style "font-size: 12px; color: var(--text-muted);"} "Vessel Registered"]
         [:div.verif-status (if (:vessel_valid v)
                              [:span.pass-text "✔ VALID IMO"]
                              [:span.fail-text "✘ UNKNOWN IMO"])]]
        [:div.verif-card {:class (if (:density_valid v) "pass" "fail")}
         [:div {:style "font-size: 12px; color: var(--text-muted);"} "Fuel Density (15°C)"]
         [:div.verif-status (if (:density_valid v)
                              [:span.pass-text "✔ ISO 8217 PASS"]
                              [:span.fail-text "✘ SPEC OUT OF RANGE"])]]
        [:div.verif-card {:class (if (:sulfur_valid v) "pass" "fail")}
         [:div {:style "font-size: 12px; color: var(--text-muted);"} "Sulfur Regulations"]
         [:div.verif-status (if (:sulfur_valid v)
                              [:span.pass-text "✔ IMO COMPLIANT"]
                              [:span.fail-text "✘ EXCESSIVE SULFUR"])]]
        [:div.verif-card {:class (if (:barge_valid v) "pass" "fail")}
         [:div {:style "font-size: 12px; color: var(--text-muted);"} "MPA licensed Supplier"]
         [:div.verif-status (if (:barge_valid v)
                              [:span.pass-text "✔ LICENSED BARGE"]
                              [:span.fail-text "✘ UNLICENSED BARGE"])]]]

       ;; Error messages list
       (when (and v (seq (:errors v)))
         [:div {:style "margin-bottom: 20px; padding: 12px; border-radius: 8px; border: 1px solid var(--border-glass); background: rgba(239, 68, 68, 0.05); font-size: 12px;"}
          [:strong {:style "color: var(--danger); display:block; margin-bottom:6px;"} "Compliance Flags / Warnings:"]
          [:ul {:style "list-style-type: none; display: flex; flex-direction: column; gap: 4px;"}
           (for [err (:errors v)]
             [:li {:style "color: var(--text-muted);"} "• " err])]])

       ;; ORB Entry preview
       [:div.card-title "MARPOL Oil Record Book (ORB) Draft Log"]
       [:div.orb-preview (:orb_entry c)]

       ;; Sign-off section
       [:div.card-title "Multi-Party Sign-Off"]
       [:div.signatures
        ;; Crew Sign-off
        [:div.sig-box {:class (when (:crew_signed c) "signed")}
         [:div.sig-title "Chief Engineer Signature"]
         (if (:crew_signed c)
           [:div
            [:div.sig-value (:crew_signature c)]
            [:div.sig-digital (str "Digital Seal: " (subs (notary/sha-256 (:crew_signature c)) 0 16))]]
           (if (= (:overall_status v) "PASS")
             [:button.secondary.action-btn
              {:hx-post (str "/sign/" receipt-id "/crew")
               :hx-target "#details-pane"}
              "Sign ORB Log"]
             [:span {:style "font-size: 12px; color: var(--text-muted);"} "Awaiting verification PASS"]))]
        
        ;; MPA Officer Sign-off
        [:div.sig-box {:class (when (:mpa_signed c) "signed")}
         [:div.sig-title "MPA Boarding Officer Signature"]
         (if (:mpa_signed c)
           [:div
            [:div.sig-value (:mpa_signature c)]
            [:div.sig-digital (str "Digital Seal: " (subs (notary/sha-256 (:mpa_signature c)) 0 16))]]
           (if (:crew_signed c)
             [:button.secondary.action-btn
              {:hx-post (str "/sign/" receipt-id "/mpa")
               :hx-target "#details-pane"}
              "Confirm & Sign"]
             [:span {:style "font-size: 12px; color: var(--text-muted);"} "Awaiting crew signature"]))]]

       ;; Notary / Blockchain section
       [:div.notary-section
        (cond
          (:txid c)
          [:div.blockchain-info
           [:div.info-row
            [:span.info-label "Notary Status:"]
            [:span {:style "color: var(--success); font-weight: 600;"} "✔ ANCHORED (BSV BLOCKCHAIN)"]]
           [:div.info-row
            [:span.info-label "Transaction ID (TxID):"]
            [:span.info-val (str (subs (:txid c) 0 32) "...")]]
           [:div.info-row
            [:span.info-label "OP_RETURN Notary Script:"]
            [:span.info-val {:style "font-size:10px; color:var(--purple);"}
             (str "OP_FALSE OP_RETURN \"BUNKER\" \"NOTARIZE\" \"" (subs (notary/sha-256 (:orb_entry c)) 0 16) "...\"")]]
           [:div.info-row
            [:span.info-label "Notarization Time:"]
            [:span.info-val (str (java.util.Date. (:notarized_at c)))]]]
          
          (and (:crew_signed c) (:mpa_signed c))
          [:div {:style "text-align: center; padding: 10px 0;"}
           [:button {:hx-post (str "/notarize/" receipt-id)
                     :hx-target "#details-pane"
                     :style "background: var(--purple); width: 100%;"}
            "Notarize to BSV Ledger"]]
          
          :else
          [:div.empty-state {:style "padding: 10px 0;"} "Sign-off required before notarization."])]])))

(defn dashboard-view [receipts active-receipt-id]
  [:div
   [:header
    [:div.logo
     [:div.logo-icon]
     "BUNKER" [:span.logo-sub "Compliance Platform"]]
    [:div.nav-btn-group
     [:button.secondary {:hx-post "/reset" :hx-target "body"} "Reset Database"]]]
   
   [:div.grid
    ;; Left Column: Ingestion & List
    [:div {:style "display: flex; flex-direction: column; gap: 30px;"}
     ;; Ingest Card
     [:div.card
      [:div.card-title "Fuel Receipt Ingestion Ingress"]
      [:div.scenarios
       [:button.scenario-btn {:onclick "loadScenario('valid')"} "Scenario 1: Valid VLSFO"]
       [:button.scenario-btn {:onclick "loadScenario('sulfur')"} "Scenario 2: Sulfur Violation"]
       [:button.scenario-btn {:onclick "loadScenario('density')"} "Scenario 3: Density Anomaly"]
       [:button.scenario-btn {:onclick "loadScenario('unknown')"} "Scenario 4: Mystery Vessel"]]
      [:form {:hx-post "/ingest" :hx-target "body"}
       [:textarea#raw-receipt-text {:name "receipt-text" 
                                    :placeholder "Paste Telegram / WhatsApp receipt text here..."}]
       [:button {:type "submit"} "Ingest Fuel Receipt"]]]
     
     ;; Ingested Queue Card
     [:div.card
      [:div.card-title "Ingested Pipeline Queue"]
      (receipts-sidebar receipts active-receipt-id)]]
    
    ;; Right Column: Details Pane
    [:div.card#details-pane
     (details-pane active-receipt-id)]]])

;; ---------------------------------------------------------------------
;; HTTP Handlers
;; ---------------------------------------------------------------------

(defn index-handler [_req]
  (let [receipts (db/list-receipts)
        active-id (:id (first receipts))]
    (html5-response (dashboard-view receipts active-id))))

(defn receipt-handler [req]
  (let [id (get-in req [:path-params :id])]
    {:status 200
     :headers {"Content-Type" "text/html"}
     :body (html (details-pane id))}))

(defn ingest-handler [req]
  (let [params (:form-params req)
        text (get params "receipt-text")]
    (if (str/blank? text)
      (let [receipts (db/list-receipts)]
        (html5-response (dashboard-view receipts (:id (first receipts)))))
      (let [id (str (java.util.UUID/randomUUID))
            parsed (llm/parse-receipt text)
            receipt {:id id
                     :vessel_imo (:vessel_imo parsed)
                     :bunkering_port (:bunkering_port parsed)
                     :bunker_date (:bunker_date parsed)
                     :barge_license (:barge_license parsed)
                     :fuel_type (:fuel_type parsed)
                     :density_15c (:density_15c parsed)
                     :sulfur_pct (:sulfur_pct parsed)
                     :quantity_tons (:quantity_tons parsed)
                     :raw_text text
                     :parsed_json parsed
                     :status "pending_verification"
                     :created_at (System/currentTimeMillis)}]
        
        ;; Ingest to db
        (db/insert-receipt! receipt)
        ;; Run MPA verification
        (verification/verify-receipt receipt)
        ;; Run MARPOL compliance ORB generator
        (compliance/create-compliance-record! receipt)
        
        (let [receipts (db/list-receipts)]
          (html5-response (dashboard-view receipts id)))))))

(defn sign-handler [req]
  (let [id (get-in req [:path-params :id])
        role (get-in req [:path-params :role])]
    (cond
      (= role "crew")
      (db/update-compliance-signatures! id {:crew_signed true
                                            :crew_signature "CHIEF ENG. SERGEY A."
                                            :crew_signed_at (System/currentTimeMillis)})
      
      (= role "mpa")
      (db/update-compliance-signatures! id {:mpa_signed true
                                            :mpa_signature "MPA OFFICER WONG K. H."
                                            :mpa_signed_at (System/currentTimeMillis)}))
    
    {:status 200
     :headers {"Content-Type" "text/html"}
     :body (html (details-pane id))}))

(defn notarize-handler [req]
  (let [id (get-in req [:path-params :id])]
    (notary/notarize-record! id)
    {:status 200
     :headers {"Content-Type" "text/html"}
     :body (html (details-pane id))}))

(defn reset-handler [_req]
  (db/clear-all!)
  (db/db-init!)
  (let [receipts (db/list-receipts)]
    (html5-response (dashboard-view receipts nil))))

;; ---------------------------------------------------------------------
;; Router & Server Setup
;; ---------------------------------------------------------------------

(def routes
  [["/" {:get index-handler}]
   ["/receipt/:id" {:get receipt-handler}]
   ["/ingest" {:post ingest-handler}]
   ["/sign/:id/:role" {:post sign-handler}]
   ["/notarize/:id" {:post notarize-handler}]
   ["/reset" {:post reset-handler}]])

(defn app []
  (ring/ring-handler
    (ring/router routes)
    (ring/routes
      (ring/create-default-handler))
    {:middleware [wrap-params]}))

(defonce server (atom nil))

(defn start-server! []
  (when-not @server
    (db/db-init!)
    (let [jetty-srv (jetty/run-jetty (app) {:port 8080 :join? false})]
      (reset! server jetty-srv)
      (log/info "Server running on port 8080"))))

(defn stop-server! []
  (when-let [srv @server]
    (.stop srv)
    (reset! server nil)
    (log/info "Server stopped")))
