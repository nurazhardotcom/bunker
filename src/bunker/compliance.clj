(ns bunker.compliance
  "MARPOL Annex I compliance logger. Automatically generates standardized
   Oil Record Book (ORB) entries for bunkering operations."
  (:require [bunker.db :as db]
            [clojure.string :as str]))

(defn generate-orb-entry
  "Generate a standardized MARPOL Annex I Oil Record Book Part I (Machinery Space)
   entry under Section H (Bunkering of fuel oil or bulk lubricating oil)."
  [receipt]
  (let [date (or (:bunker_date receipt) (:bunker-date receipt) "2026-06-21")
        port (or (:bunkering_port receipt) (:bunkering-port receipt) "Singapore")
        fuel (or (:fuel_type receipt) (:fuel-type receipt) "VLSFO")
        qty (or (:quantity_tons receipt) (:quantity-tons receipt) 0.0)
        density (or (:density_15c receipt) (:density-15c receipt) 0.0)
        sulfur (or (:sulfur_pct receipt) (:sulfur-pct receipt) 0.0)
        barge (or (:barge_license receipt) (:barge-license receipt) "SB0000X")
        vessel-imo (or (:vessel_imo receipt) (:vessel-imo receipt) "0000000")
        vessel (db/get-vessel vessel-imo)
        vessel-name (or (:name vessel) (:vessel_name receipt) "Unknown Vessel")
        
        ;; Simulate double bottom (DB) fuel tanks allocation based on vessel size / quantity
        tanks (cond
                (> qty 1000) "DB 1 Port (P), DB 1 Starboard (S), DB 2 P, DB 2 S"
                (> qty 500)  "DB 1 Port (P) & DB 1 Starboard (S)"
                :else        "DB 3 Port (P) Center")]
    (str/join "\n"
      ["=============================================================="
       "          MARPOL ANNEX I - OIL RECORD BOOK - PART I           "
       "        (Machinery Space Operations - All Ships)             "
       "=============================================================="
       (str "VESSEL: " (str/upper-case vessel-name) " (IMO " vessel-imo ")")
       (str "DATE OF OPERATION: " date)
       (str "PORT/PLACE OF OPERATION: " (str/upper-case port))
       ""
       "SECTION H: BUNKERING OF FUEL OIL"
       "--------------------------------------------------------------"
       (str "26.1  Date and place of bunkering:")
       (str "      - Date:  " date)
       (str "      - Place: " port)
       ""
       (str "26.2  Kind and quantity of fuel oil bunkered:")
       (str "      - Fuel Type: " fuel)
       (str "      - Quantity:  " qty " Metric Tons (MT)")
       (str "      - Allocated Tanks: " tanks)
       ""
       (str "26.3  Density and Sulfur specifications:")
       (str "      - Density at 15°C: " density " kg/m³ (ISO 8217)")
       (str "      - Sulfur content:  " sulfur "% m/m (regulated)")
       ""
       (str "26.4  Supplier Details:")
       (str "      - Bunker Barge License: " barge)
       "=============================================================="])))

(defn create-compliance-record!
  "Create and persist a compliance record for an ingested receipt."
  [receipt]
  (let [entry (generate-orb-entry receipt)
        record {:receipt_id (:id receipt)
                :orb_entry entry
                :crew_signed false
                :crew_signature nil
                :crew_signed_at nil
                :mpa_signed false
                :mpa_signature nil
                :mpa_signed_at nil
                :txid nil
                :notarized_at nil}]
    (db/insert-compliance! record)
    record))
