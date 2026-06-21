(ns bunker.verification
  "Validation engine implementing Maritime and Port Authority of Singapore (MPA)
   bunkering standards, fuel specifications, and IMO regulations."
  (:require [bunker.db :as db]
            [clojure.string :as str]
            [clojure.tools.logging :as log]))

;; ---------------------------------------------------------------------
;; Fuel Specifications (IMO / ISO 8217 limits)
;; ---------------------------------------------------------------------

(def fuel-density-limits
  "Allowed density ranges in kg/m3 at 15C per ISO 8217 fuel specs."
  {"VLSFO" {:min 850.0 :max 991.0}
   "HSFO"  {:min 900.0 :max 1010.0}
   "MGO"   {:min 820.0 :max 890.0}
   "MDO"   {:min 820.0 :max 890.0}})

(def fuel-sulfur-limits
  "Maximum allowable sulfur content (% m/m) under IMO regulations.
   Note: HSFO (>0.5%) requires scrubber validation."
  {"VLSFO" 0.50
   "HSFO"  3.50  ; HSFO has a high limit but requires EGCS (Scrubber)
   "MGO"   0.10
   "MDO"   0.10})

;; ---------------------------------------------------------------------
;; Verification Engine
;; ---------------------------------------------------------------------

(defn verify-receipt
  "Verify parsed receipt fields against vessel db and MPA SG rules.
   Updates database and sets receipt status."
  [receipt]
  (let [receipt-id (:id receipt)
        vessel-imo (:vessel_imo receipt)
        barge-license (:barge_license receipt)
        fuel-type (str/upper-case (or (:fuel_type receipt) "VLSFO"))
        density (:density_15c receipt)
        sulfur (:sulfur_pct receipt)
        
        ;; 1. Check Vessel Validity
        vessel (db/get-vessel vessel-imo)
        vessel-valid? (some? vessel)
        
        ;; 2. Check Fuel Density
        density-limits (get fuel-density-limits fuel-type)
        density-valid? (if density-limits
                         (and (>= density (:min density-limits))
                              (<= density (:max density-limits)))
                         false)
        
        ;; 3. Check Sulfur Content
        sulfur-limit (get fuel-sulfur-limits fuel-type 0.50)
        sulfur-valid? (if (= fuel-type "HSFO")
                        ;; HSFO is allowed only if vessel is capable of scrubbers.
                        ;; We flag a warning/fail if it is over 3.5%, or if it's over 0.5% without a scrubber note.
                        ;; Let's make it simple: VLSFO and MGO/MDO are strictly verified against their caps.
                        ;; HSFO has a cap of 3.5% but we warn that it requires a scrubber.
                        (<= sulfur 3.50)
                        (<= sulfur sulfur-limit))
        
        ;; 4. Check Barge License
        ;; Singapore bunker barges must start with prefix "SB" followed by numbers and letter
        barge-valid? (some? (re-matches #"(?i)SB\d+[A-Z]" barge-license))
        
        ;; Compile Errors
        errors (cond-> []
                 (not vessel-valid?)
                 (conj (str "Vessel IMO " vessel-imo " not found in registered vessel database."))
                 
                 (not density-limits)
                 (conj (str "Unsupported or unrecognized fuel type: " fuel-type))
                 
                 (and density-limits (not density-valid?))
                 (conj (str "Density of " density " kg/m³ is outside the allowed range [" 
                            (:min density-limits) ", " (:max density-limits) "] for " fuel-type "."))
                 
                 (not sulfur-valid?)
                 (conj (str "Sulfur content of " sulfur "% m/m exceeds the IMO cap of " 
                            sulfur-limit "% m/m for " fuel-type "."))
                 
                 (and (= fuel-type "HSFO") (> sulfur 0.50))
                 (conj "Warning: High Sulfur Fuel Oil (HSFO) bunkered inside Singapore port limits requires active exhaust gas cleaning systems (EGCS / Scrubbers).")

                 (not barge-valid?)
                 (conj (str "Invalid bunker barge license: " barge-license ". Must be an MPA SG license (prefix SB).")))
        
        ;; Determine overall pass/fail status
        overall-status (if (and vessel-valid? density-valid? sulfur-valid? barge-valid?)
                         "PASS"
                         "FAIL")
        
        verification-record {:receipt_id receipt-id
                             :vessel_valid vessel-valid?
                             :density_valid density-valid?
                             :sulfur_valid sulfur-valid?
                             :barge_valid barge-valid?
                             :overall_status overall-status
                             :errors errors
                             :verified_at (System/currentTimeMillis)}]
    
    ;; 1. Save verification results to DB
    (db/insert-verification! verification-record)
    
    ;; 2. Update receipt state
    (db/update-receipt-status! receipt-id (if (= overall-status "PASS")
                                            "verified"
                                            "rejected"))
    
    (log/info "Verification complete for receipt" receipt-id "- Result:" overall-status)
    verification-record))
