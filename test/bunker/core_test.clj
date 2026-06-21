(ns bunker.core-test
  "Unit tests for the Bunker Maritime Compliance platform core pipelines."
  (:require [clojure.test :refer [deftest is testing]]
            [clojure.string :as str]
            [bunker.db :as db]
            [bunker.llm :as llm]
            [bunker.verification :as verification]
            [bunker.compliance :as compliance]
            [bunker.notary :as notary]))

(deftest test-rules-parser
  (testing "Deterministic regex parser extracts fields correctly"
    (let [text "Chief Engineer reporting: Bunkering completed at Singapore Port today 2026-06-21. Vessel: VALIANT PEGASUS (IMO 9812468). Bunkered 750.5 MT of VLSFO from barge SB3829A. Density at 15C is 975.4 kg/m3. Sulfur content is 0.42% m/m."
          parsed (llm/parse-via-rules text)]
      (is (= "9812468" (:vessel_imo parsed)))
      (is (= "VALIANT PEGASUS" (:vessel_name parsed)))
      (is (= "Singapore" (:bunkering_port parsed)))
      (is (= "2026-06-21" (:bunker_date parsed)))
      (is (= "SB3829A" (:barge_license parsed)))
      (is (= "VLSFO" (:fuel_type parsed)))
      (is (= 975.4 (:density_15c parsed)))
      (is (= 0.42 (:sulfur_pct parsed)))
      (is (= 750.5 (:quantity_tons parsed))))))

(deftest test-verification-engine
  (db/clear-all!)
  (db/db-init!)
  
  (testing "Valid VLSFO receipt passes verification"
    (let [receipt {:id "test-valid-1"
                   :vessel_imo "9812468"
                   :barge_license "SB3829A"
                   :fuel_type "VLSFO"
                   :density_15c 975.0
                   :sulfur_pct 0.45
                   :quantity_tons 500.0
                   :raw_text "Valid bunkering"
                   :created_at (System/currentTimeMillis)
                   :status "pending"}]
      (db/insert-receipt! receipt)
      (let [verif (verification/verify-receipt receipt)]
        (is (= "PASS" (:overall_status verif)))
        (is (true? (:vessel_valid verif)))
        (is (true? (:density_valid verif)))
        (is (true? (:sulfur_valid verif)))
        (is (true? (:barge_valid verif)))
        (is (empty? (:errors verif)))
        (is (= "verified" (:status (db/get-receipt "test-valid-1")))))))

  (testing "VLSFO receipt with excessive sulfur fails"
    (let [receipt {:id "test-invalid-sulfur"
                   :vessel_imo "9812468"
                   :barge_license "SB3829A"
                   :fuel_type "VLSFO"
                   :density_15c 975.0
                   :sulfur_pct 0.55 ; Over the 0.50% cap
                   :quantity_tons 500.0
                   :raw_text "Excessive sulfur bunkering"
                   :created_at (System/currentTimeMillis)
                   :status "pending"}]
      (db/insert-receipt! receipt)
      (let [verif (verification/verify-receipt receipt)]
        (is (= "FAIL" (:overall_status verif)))
        (is (false? (:sulfur_valid verif)))
        (is (seq (:errors verif)))
        (is (= "rejected" (:status (db/get-receipt "test-invalid-sulfur")))))))

  (testing "Receipt with out-of-range density fails"
    (let [receipt {:id "test-invalid-density"
                   :vessel_imo "9812468"
                   :barge_license "SB3829A"
                   :fuel_type "MGO"
                   :density_15c 910.0 ; Too high for MGO (max 890)
                   :sulfur_pct 0.08
                   :quantity_tons 300.0
                   :raw_text "Invalid density bunkering"
                   :created_at (System/currentTimeMillis)
                   :status "pending"}]
      (db/insert-receipt! receipt)
      (let [verif (verification/verify-receipt receipt)]
        (is (= "FAIL" (:overall_status verif)))
        (is (false? (:density_valid verif)))
        (is (seq (:errors verif)))))

    (testing "Invalid barge license format fails"
      (let [receipt {:id "test-invalid-barge"
                     :vessel_imo "9812468"
                     :barge_license "XYZ9999" ; Invalid license prefix
                     :fuel_type "VLSFO"
                     :density_15c 950.0
                     :sulfur_pct 0.40
                     :quantity_tons 400.0
                     :raw_text "Invalid barge bunkering"
                     :created_at (System/currentTimeMillis)
                     :status "pending"}]
        (db/insert-receipt! receipt)
        (let [verif (verification/verify-receipt receipt)]
          (is (= "FAIL" (:overall_status verif)))
          (is (false? (:barge_valid verif))))))))

(deftest test-compliance-record-and-notary
  (db/clear-all!)
  (db/db-init!)
  
  (let [receipt {:id "test-notary-1"
                 :vessel_imo "9812468"
                 :barge_license "SB3829A"
                 :fuel_type "VLSFO"
                 :density_15c 975.0
                 :sulfur_pct 0.45
                 :quantity_tons 750.0
                 :raw_text "Standard bunkering"
                 :created_at (System/currentTimeMillis)
                 :status "pending"}]
    (db/insert-receipt! receipt)
    (verification/verify-receipt receipt)
    
    (testing "Compliance log generation contains key fields"
      (let [c-rec (compliance/create-compliance-record! receipt)]
        (is (some? c-rec))
        (is (false? (:crew_signed c-rec)))
        (is (str/includes? (:orb_entry c-rec) "SECTION H: BUNKERING OF FUEL OIL"))
        (is (str/includes? (:orb_entry c-rec) "VALIANT PEGASUS"))
        (is (str/includes? (:orb_entry c-rec) "SB3829A"))))

    (testing "Notarization fails when missing signatures"
      (let [notarize-res (notary/notarize-record! "test-notary-1")]
        (is (some? (:error notarize-res)))
        (is (nil? (:txid notarize-res)))))

    (testing "Notarization succeeds when fully signed off"
      ;; Apply signatures
      (db/update-compliance-signatures! "test-notary-1"
                                         {:crew_signed true
                                          :crew_signature "CHIEF ENG. SERGEY A."
                                          :crew_signed_at (System/currentTimeMillis)})
      (db/update-compliance-signatures! "test-notary-1"
                                         {:mpa_signed true
                                          :mpa_signature "MPA OFFICER WONG K. H."
                                          :mpa_signed_at (System/currentTimeMillis)})
      
      (let [notarize-res (notary/notarize-record! "test-notary-1")]
        (is (some? (:txid notarize-res)))
        (is (= "confirmed" (:status notarize-res)))
        (is (= 852914 (:block_height notarize-res)))
        (is (= "notarized" (:status (db/get-receipt "test-notary-1"))))))))
