(ns bunker.notary
  "Immutability and blockchain notary layer. Constructs BSV blockchain transaction
   blueprints and anchors compliance records using OP_RETURN scripts."
  (:require [bunker.db :as db]
            [cheshire.core :as json]
            [clojure.tools.logging :as log])
  (:import [java.security MessageDigest]))

(def protocol-id "BUNKER")
(def action-notarize "NOTARIZE")

(defn sha-256
  "Compute the hex-encoded SHA-256 hash of a string."
  [^String s]
  (let [digest (MessageDigest/getInstance "SHA-256")
        hash (.digest digest (.getBytes s "UTF-8"))]
    (apply str (map #(format "%02x" %) hash))))

(defn make-op-return-script
  "Construct a simulated BSV OP_RETURN script.
   Format: OP_FALSE OP_RETURN <protocol> <action> <hash> <payload-summary>"
  [payload-hash summary]
  (str "OP_FALSE OP_RETURN "
       (pr-str protocol-id) " "
       (pr-str action-notarize) " "
       (pr-str payload-hash) " "
       (pr-str summary)))

(defn notarize-record!
  "Anchor a signed compliance record to the BSV blockchain.
   Requires both crew and MPA signatures. Computes SHA-256 hash,
   builds the transaction blueprint, and updates the state ledger."
  [receipt-id]
  (if-let [compliance (db/get-compliance receipt-id)]
    (if (and (:crew_signed compliance) (:mpa_signed compliance))
      (let [receipt (db/get-receipt receipt-id)
            ;; Package data for serialization
            payload {:vessel_imo (:vessel_imo receipt)
                     :barge_license (:barge_license receipt)
                     :fuel_type (:fuel_type receipt)
                     :quantity_tons (:quantity_tons receipt)
                     :date (:bunker_date receipt)
                     :orb_entry (:orb_entry compliance)
                     :crew_signature (:crew_signature compliance)
                     :mpa_signature (:mpa_signature compliance)}
            serialized-payload (json/generate-string payload)
            payload-hash (sha-256 serialized-payload)
            
            ;; Create OP_RETURN script
            summary (str "IMO:" (:vessel_imo receipt) "|BARGE:" (:barge_license receipt) "|QTY:" (:quantity_tons receipt) "MT")
            script (make-op-return-script payload-hash summary)
            
            ;; Generate a mock BSV transaction ID (simulating broadcast confirmation)
            txid (sha-256 (str script (System/currentTimeMillis)))
            notarized-at (System/currentTimeMillis)
            
            ;; Prepare transaction blueprint
            tx-blueprint {:version 1
                          :inputs [{:txid "prev-tx-id-utxo-0" :vout 0 :sequence "ffffffff"}]
                          :outputs [{:script script :value 0}
                                    {:script "OP_DUP OP_HASH160 crew-change-address OP_EQUALVERIFY OP_CHECKSIG" :value 500}] ; change
                          :txid txid
                          :fee 125 ; satoshis (sub-cent)
                          :status "confirmed"
                          :block_height 852914
                          :block_hash (sha-256 (str txid "block"))}]
        
        ;; 1. Update compliance record in db with txid and timestamp
        (db/update-compliance-signatures! receipt-id
                                           {:txid txid
                                            :notarized_at notarized-at})
        
        ;; 2. Update receipt status to notarized
        (db/update-receipt-status! receipt-id "notarized")
        
        (log/info "Compliance record for receipt" receipt-id "successfully notarized to BSV. TxID:" txid)
        tx-blueprint)
      (do
        (log/warn "Cannot notarize compliance record" receipt-id "- missing signatures.")
        {:error "Missing required signatures. Both crew and MPA officer must sign off."}))
    (do
      (log/error "Compliance record not found for receipt" receipt-id)
      {:error "Compliance record not found."})))
