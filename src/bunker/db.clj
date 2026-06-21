(ns bunker.db
  "State management and persistence layer for the Bunker platform.
   Supports an in-memory database fallback for seamless execution,
   with optional integration with a PostgreSQL database via next.jdbc."
  (:require [next.jdbc :as jdbc]
            [cheshire.core :as json]
            [clojure.tools.logging :as log]))

;; ---------------------------------------------------------------------
;; In-Memory DB fallback state
;; ---------------------------------------------------------------------

(defonce mem-db (atom {:vessels {}
                       :receipts {}
                       :verifications {}
                       :compliance {}}))

;; ---------------------------------------------------------------------
;; Database configuration
;; ---------------------------------------------------------------------

(def db-url (System/getenv "DATABASE_URL"))

(def db-spec
  (if db-url
    {:connection-uri db-url}
    ;; Default local development spec (won't be used unless DATABASE_URL is set)
    {:dbtype "postgresql"
     :dbname "bunker"
     :host "localhost"
     :port 5432
     :user "postgres"
     :password "postgres"}))

(defn use-postgres?
  "Check if Postgres should be used based on DATABASE_URL presence
   and whether we can successfully connect."
  []
  (and db-url
       (try
         (with-open [conn (jdbc/get-connection db-spec)]
           (not (.isClosed conn)))
         (catch Exception e
           (log/warn "Could not connect to Postgres, falling back to in-memory store. Error:" (.getMessage e))
           false))))

;; ---------------------------------------------------------------------
;; Database initialization (Migrations)
;; ---------------------------------------------------------------------

(def create-tables-sql
  ["CREATE TABLE IF NOT EXISTS vessels (
      imo VARCHAR(20) PRIMARY KEY,
      name VARCHAR(100) NOT NULL,
      flag VARCHAR(50),
      gt INT,
      vessel_type VARCHAR(50)
    );"
   
   "CREATE TABLE IF NOT EXISTS receipts (
      id VARCHAR(50) PRIMARY KEY,
      vessel_imo VARCHAR(20),
      bunkering_port VARCHAR(100),
      bunker_date VARCHAR(50),
      barge_license VARCHAR(20),
      fuel_type VARCHAR(20),
      density_15c DOUBLE PRECISION,
      sulfur_pct DOUBLE PRECISION,
      quantity_tons DOUBLE PRECISION,
      raw_text TEXT,
      parsed_json TEXT,
      status VARCHAR(30),
      created_at BIGINT
    );"

   "CREATE TABLE IF NOT EXISTS verifications (
      receipt_id VARCHAR(50) PRIMARY KEY REFERENCES receipts(id) ON DELETE CASCADE,
      vessel_valid BOOLEAN,
      density_valid BOOLEAN,
      sulfur_valid BOOLEAN,
      barge_valid BOOLEAN,
      overall_status VARCHAR(10),
      errors TEXT,
      verified_at BIGINT
    );"

   "CREATE TABLE IF NOT EXISTS compliance (
      receipt_id VARCHAR(50) PRIMARY KEY REFERENCES receipts(id) ON DELETE CASCADE,
      orb_entry TEXT,
      crew_signed BOOLEAN,
      crew_signature TEXT,
      crew_signed_at BIGINT,
      mpa_signed BOOLEAN,
      mpa_signature TEXT,
      mpa_signed_at BIGINT,
      txid VARCHAR(100),
      notarized_at BIGINT
    );"])

(def default-vessels
  [{:imo "9812468" :name "VALIANT PEGASUS" :flag "Singapore" :gt 43000 :vessel_type "Container Ship"}
   {:imo "9234567" :name "OCEAN MERCURY" :flag "Panama" :gt 28000 :vessel_type "Bulk Carrier"}
   {:imo "9456789" :name "SOVEREIGN ORION" :flag "Marshall Islands" :gt 150000 :vessel_type "Crude Oil Tanker"}])

(defn seed-vessels!
  "Seed default mock vessels for validation"
  [db-type]
  (if (= db-type :postgres)
    (jdbc/with-transaction [tx db-spec]
      (doseq [v default-vessels]
        (jdbc/execute! tx
          ["INSERT INTO vessels (imo, name, flag, gt, vessel_type)
            VALUES (?, ?, ?, ?, ?)
            ON CONFLICT (imo) DO NOTHING"
           (:imo v) (:name v) (:flag v) (:gt v) (:vessel_type v)])))
    (swap! mem-db update :vessels
           (fn [vessels]
             (reduce (fn [m v] (assoc m (:imo v) v)) vessels default-vessels)))))

(defn db-init!
  "Initialize database schemas and seed default vessels."
  []
  (if (use-postgres?)
    (try
      (log/info "Initializing PostgreSQL tables...")
      (jdbc/with-transaction [tx db-spec]
        (doseq [sql create-tables-sql]
          (jdbc/execute! tx [sql])))
      (seed-vessels! :postgres)
      (log/info "PostgreSQL tables initialized and seeded successfully.")
      true
      (catch Exception e
        (log/error e "Failed to initialize PostgreSQL database, using in-memory.")
        (seed-vessels! :memory)
        false))
    (do
      (log/info "Initializing In-Memory Database...")
      (seed-vessels! :memory)
      (log/info "In-Memory Database initialized and seeded successfully.")
      false)))

;; ---------------------------------------------------------------------
;; Data Access Functions
;; ---------------------------------------------------------------------

(defn get-vessel [imo]
  (if (use-postgres?)
    (try
      (first (jdbc/execute! db-spec ["SELECT * FROM vessels WHERE imo = ?" imo]))
      (catch Exception e
        (log/error e "Postgres error on get-vessel")
        (get-in @mem-db [:vessels imo])))
    (get-in @mem-db [:vessels imo])))

(defn insert-vessel! [vessel]
  (if (use-postgres?)
    (try
      (jdbc/execute! db-spec
        ["INSERT INTO vessels (imo, name, flag, gt, vessel_type) VALUES (?, ?, ?, ?, ?)"
         (:imo vessel) (:name vessel) (:flag vessel) (:gt vessel) (:vessel_type vessel)])
      (catch Exception e
        (log/error e "Postgres error on insert-vessel!")))
    (swap! mem-db assoc-in [:vessels (:imo vessel)] vessel)))

(defn get-receipt [id]
  (if (use-postgres?)
    (try
      (when-let [r (first (jdbc/execute! db-spec ["SELECT * FROM receipts WHERE id = ?" id]))]
        ;; Convert keys and parse JSON
        {:id (:receipts/id r)
         :vessel_imo (:receipts/vessel_imo r)
         :bunkering_port (:receipts/bunkering_port r)
         :bunker_date (:receipts/bunker_date r)
         :barge_license (:receipts/barge_license r)
         :fuel_type (:receipts/fuel_type r)
         :density_15c (:receipts/density_15c r)
         :sulfur_pct (:receipts/sulfur_pct r)
         :quantity_tons (:receipts/quantity_tons r)
         :raw_text (:receipts/raw_text r)
         :parsed_json (json/parse-string (:receipts/parsed_json r) true)
         :status (:receipts/status r)
         :created_at (:receipts/created_at r)})
      (catch Exception e
        (log/error e "Postgres error on get-receipt")
        (get-in @mem-db [:receipts id])))
    (get-in @mem-db [:receipts id])))

(defn list-receipts []
  (if (use-postgres?)
    (try
      (map (fn [r]
             {:id (:receipts/id r)
              :vessel_imo (:receipts/vessel_imo r)
              :bunkering_port (:receipts/bunkering_port r)
              :bunker_date (:receipts/bunker_date r)
              :barge_license (:receipts/barge_license r)
              :fuel_type (:receipts/fuel_type r)
              :density_15c (:receipts/density_15c r)
              :sulfur_pct (:receipts/sulfur_pct r)
              :quantity_tons (:receipts/quantity_tons r)
              :raw_text (:receipts/raw_text r)
              :parsed_json (json/parse-string (:receipts/parsed_json r) true)
              :status (:receipts/status r)
              :created_at (:receipts/created_at r)})
           (jdbc/execute! db-spec ["SELECT * FROM receipts ORDER BY created_at DESC"]))
      (catch Exception e
        (log/error e "Postgres error on list-receipts")
        (reverse (sort-by :created_at (vals (get @mem-db :receipts))))))
    (reverse (sort-by :created_at (vals (get @mem-db :receipts))))))

(defn insert-receipt! [receipt]
  (if (use-postgres?)
    (try
      (jdbc/execute! db-spec
        ["INSERT INTO receipts (id, vessel_imo, bunkering_port, bunker_date, barge_license, fuel_type, density_15c, sulfur_pct, quantity_tons, raw_text, parsed_json, status, created_at)
          VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)"
         (:id receipt)
         (:vessel_imo receipt)
         (:bunkering_port receipt)
         (:bunker_date receipt)
         (:barge_license receipt)
         (:fuel_type receipt)
         (:density_15c receipt)
         (:sulfur_pct receipt)
         (:quantity_tons receipt)
         (:raw_text receipt)
         (json/generate-string (:parsed_json receipt))
         (:status receipt)
         (:created_at receipt)])
      (catch Exception e
        (log/error e "Postgres error on insert-receipt!")))
    (swap! mem-db assoc-in [:receipts (:id receipt)] receipt)))

(defn update-receipt-status! [id status]
  (if (use-postgres?)
    (try
      (jdbc/execute! db-spec ["UPDATE receipts SET status = ? WHERE id = ?" status id])
      (catch Exception e
        (log/error e "Postgres error on update-receipt-status!")))
    (swap! mem-db update-in [:receipts id] assoc :status status)))

(defn get-verification [receipt-id]
  (if (use-postgres?)
    (try
      (when-let [v (first (jdbc/execute! db-spec ["SELECT * FROM verifications WHERE receipt_id = ?" receipt-id]))]
        {:receipt_id (:verifications/receipt_id v)
         :vessel_valid (:verifications/vessel_valid v)
         :density_valid (:verifications/density_valid v)
         :sulfur_valid (:verifications/sulfur_valid v)
         :barge_valid (:verifications/barge_valid v)
         :overall_status (:verifications/overall_status v)
         :errors (json/parse-string (:verifications/errors v) true)
         :verified_at (:verifications/verified_at v)})
      (catch Exception e
        (log/error e "Postgres error on get-verification")
        (get-in @mem-db [:verifications receipt-id])))
    (get-in @mem-db [:verifications receipt-id])))

(defn insert-verification! [v]
  (if (use-postgres?)
    (try
      (jdbc/execute! db-spec
        ["INSERT INTO verifications (receipt_id, vessel_valid, density_valid, sulfur_valid, barge_valid, overall_status, errors, verified_at)
          VALUES (?, ?, ?, ?, ?, ?, ?, ?)
          ON CONFLICT (receipt_id) DO UPDATE SET
            vessel_valid = EXCLUDED.vessel_valid,
            density_valid = EXCLUDED.density_valid,
            sulfur_valid = EXCLUDED.sulfur_valid,
            barge_valid = EXCLUDED.barge_valid,
            overall_status = EXCLUDED.overall_status,
            errors = EXCLUDED.errors,
            verified_at = EXCLUDED.verified_at"
         (:receipt_id v)
         (:vessel_valid v)
         (:density_valid v)
         (:sulfur_valid v)
         (:barge_valid v)
         (:overall_status v)
         (json/generate-string (:errors v))
         (:verified_at v)])
      (catch Exception e
        (log/error e "Postgres error on insert-verification!")))
    (swap! mem-db assoc-in [:verifications (:receipt_id v)] v)))

(defn get-compliance [receipt-id]
  (if (use-postgres?)
    (try
      (when-let [c (first (jdbc/execute! db-spec ["SELECT * FROM compliance WHERE receipt_id = ?" receipt-id]))]
        {:receipt_id (:compliance/receipt_id c)
         :orb_entry (:compliance/orb_entry c)
         :crew_signed (:compliance/crew_signed c)
         :crew_signature (:compliance/crew_signature c)
         :crew_signed_at (:compliance/crew_signed_at c)
         :mpa_signed (:compliance/mpa_signed c)
         :mpa_signature (:compliance/mpa_signature c)
         :mpa_signed_at (:compliance/mpa_signed_at c)
         :txid (:compliance/txid c)
         :notarized_at (:compliance/notarized_at c)})
      (catch Exception e
        (log/error e "Postgres error on get-compliance")
        (get-in @mem-db [:compliance receipt-id])))
    (get-in @mem-db [:compliance receipt-id])))

(defn insert-compliance! [c]
  (if (use-postgres?)
    (try
      (jdbc/execute! db-spec
        ["INSERT INTO compliance (receipt_id, orb_entry, crew_signed, crew_signature, crew_signed_at, mpa_signed, mpa_signature, mpa_signed_at, txid, notarized_at)
          VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
          ON CONFLICT (receipt_id) DO NOTHING"
         (:receipt_id c)
         (:orb_entry c)
         (:crew_signed c)
         (:crew_signature c)
         (:crew_signed_at c)
         (:mpa_signed c)
         (:mpa_signature c)
         (:mpa_signed_at c)
         (:txid c)
         (:notarized_at c)])
      (catch Exception e
        (log/error e "Postgres error on insert-compliance!")))
    (swap! mem-db assoc-in [:compliance (:receipt_id c)] c)))

(defn update-compliance-signatures! [receipt-id updates]
  (if (use-postgres?)
    (try
      (let [sets (clojure.string/join ", " (map (fn [[k _]] (str (name k) " = ?")) updates))
            vals (concat (vals updates) [receipt-id])
            sql (apply vector (str "UPDATE compliance SET " sets " WHERE receipt_id = ?") vals)]
        (jdbc/execute! db-spec sql))
      (catch Exception e
        (log/error e "Postgres error on update-compliance-signatures!")))
    (swap! mem-db update-in [:compliance receipt-id] merge updates)))

(defn clear-all! []
  (if (use-postgres?)
    (try
      (jdbc/with-transaction [tx db-spec]
        (jdbc/execute! tx ["DELETE FROM compliance"])
        (jdbc/execute! tx ["DELETE FROM verifications"])
        (jdbc/execute! tx ["DELETE FROM receipts"])
        (jdbc/execute! tx ["DELETE FROM vessels"]))
      (catch Exception e
        (log/error e "Postgres error on clear-all!")))
    (clojure.core/reset! mem-db {:vessels {}
                                 :receipts {}
                                 :verifications {}
                                 :compliance {}})))
