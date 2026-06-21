(ns bunker.llm
  "Natural language parsing module using LLM API with regex fallback.
   Extracts structured bunker receipt details from informal chat messages."
  (:require [clj-http.client :as http]
            [cheshire.core :as json]
            [clojure.string :as str]
            [clojure.tools.logging :as log]))

;; ---------------------------------------------------------------------
;; API Keys and config
;; ---------------------------------------------------------------------

(def gemini-api-key (System/getenv "GEMINI_API_KEY"))
(def openai-api-key (System/getenv "OPENAI_API_KEY"))

;; ---------------------------------------------------------------------
;; Regex / Rules-based Fallback Parser
;; ---------------------------------------------------------------------

(defn- extract-regex [text regex default-val]
  (if-let [match (re-find regex text)]
    (if (vector? match) (second match) match)
    default-val))

(defn parse-via-rules
  "Extract bunkering data from text using standard regex matching."
  [text]
  (let [clean-text (str/replace text #"\n" " ")
        ;; Extracts 7 digit IMO number
        imo (extract-regex clean-text #"(?i)IMO\s*(\d{7})" "0000000")
        ;; Extracts vessel name
        vessel-name (or (extract-regex clean-text #"(?i)vessel:\s*([A-Za-z\s]+?)(?=\s*\(|IMO|\.|\,|$)" nil)
                        "UNKNOWN VESSEL")
        ;; Extracts Port of bunkering (defaults to Singapore)
        port (extract-regex clean-text #"(?i)(Singapore|Rotterdam|Fujairah|Shanghai)" "Singapore")
        ;; Extracts Date (YYYY-MM-DD)
        date (extract-regex clean-text #"(\d{4}-\d{2}-\d{2})" "2026-06-21")
        ;; Extracts Barge License (prefix SB followed by numbers and letter)
        barge (extract-regex clean-text #"(?i)(SB\d+[A-Z])" "SB0000X")
        ;; Extracts Fuel Type
        fuel (str/upper-case (extract-regex clean-text #"(?i)(VLSFO|HSFO|MGO|MDO|ULSFO)" "VLSFO"))
        ;; Extracts Density at 15C
        density (try (Double/parseDouble (extract-regex clean-text #"(?i)\b(?:density|dens|d)\b\s*[:=]?\s*(?:at\s*15c)?\s*[:=]?\s*(?:is)?\s*(\d{3}(?:\.\d+)?)" "900.0"))
                     (catch Exception _ 900.0))
        ;; Extracts Sulfur content
        sulfur (try (Double/parseDouble (extract-regex clean-text #"(?i)\b(?:sulfur|sulphur|s)\b\s*(?:content)?\s*[:=]?\s*(?:is)?\s*(\d+(?:\.\d+)?)\s*%" "0.50"))
                    (catch Exception _ 0.50))
        ;; Extracts Quantity in tons
        quantity (try (Double/parseDouble (extract-regex clean-text #"(?i)(\d+(?:\.\d+)?)\s*(?:MT|tons|tonnes)" "500.0"))
                      (catch Exception _ 500.0))]
    {:vessel_imo imo
     :vessel_name (str/trim vessel-name)
     :bunkering_port port
     :bunker_date date
     :barge_license (str/upper-case barge)
     :fuel_type fuel
     :density_15c density
     :sulfur_pct sulfur
     :quantity_tons quantity}))

;; ---------------------------------------------------------------------
;; API-based Parsers (Gemini & OpenAI)
;; ---------------------------------------------------------------------

(defn parse-via-gemini
  "Call Google Gemini API to parse fuel receipt text."
  [api-key text]
  (let [url (str "https://generativelanguage.googleapis.com/v1beta/models/gemini-1.5-flash:generateContent?key=" api-key)
        prompt (str "You are a maritime compliance agent. Parse the following bunkering receipt log message into a structured JSON object.
                    
                    Text: \"" text "\"

                    Extract these fields (keep keys exactly as listed):
                    1. vessel_imo: 7-digit string (e.g. \"9812468\")
                    2. vessel_name: string (e.g. \"VALIANT PEGASUS\")
                    3. bunkering_port: string (e.g. \"Singapore\")
                    4. bunker_date: YYYY-MM-DD string (e.g. \"2026-06-21\")
                    5. barge_license: MPA license string (e.g. \"SB3829A\")
                    6. fuel_type: string (one of \"VLSFO\", \"HSFO\", \"MGO\", \"MDO\")
                    7. density_15c: number (density at 15C in kg/m3, e.g. 975.4)
                    8. sulfur_pct: number (sulfur percentage, e.g. 0.42)
                    9. quantity_tons: number (quantity bunkered in metric tons, e.g. 750.0)

                    Respond ONLY with a valid JSON object. Do not include markdown codeblocks or explanations.")
        body {:contents [{:parts [{:text prompt}]}]
              :generationConfig {:responseMimeType "application/json"}}
        resp (http/post url {:body (json/generate-string body)
                             :headers {"Content-Type" "application/json"}
                             :socket-timeout 10000
                             :connection-timeout 5000})
        raw-resp (json/parse-string (:body resp) true)
        json-str (get-in raw-resp [:candidates 0 :content :parts 0 :text])]
    (json/parse-string json-str true)))

(defn parse-via-openai
  "Call OpenAI GPT-4o-mini API to parse fuel receipt text."
  [api-key text]
  (let [url "https://api.openai.com/v1/chat/completions"
        prompt "Parse the following bunkering receipt log message into a structured JSON object.
                Extract these fields (keep keys exactly as listed):
                - vessel_imo (string)
                - vessel_name (string)
                - bunkering_port (string)
                - bunker_date (string, YYYY-MM-DD)
                - barge_license (string)
                - fuel_type (string, VLSFO/HSFO/MGO/MDO)
                - density_15c (number, e.g. 975.4)
                - sulfur_pct (number, e.g. 0.42)
                - quantity_tons (number, e.g. 750.0)"
        body {:model "gpt-4o-mini"
              :messages [{:role "system" :content "You output strict JSON conformant to the requested schema. No markdown."}
                         {:role "user" :content (str prompt "\n\nText: " text)}]
              :response_format {:type "json_object"}}
        resp (http/post url {:body (json/generate-string body)
                             :headers {"Content-Type" "application/json"
                                       "Authorization" (str "Bearer " api-key)}
                             :socket-timeout 10000
                             :connection-timeout 5000})
        raw-resp (json/parse-string (:body resp) true)
        json-str (get-in raw-resp [:choices 0 :message :content])]
    (json/parse-string json-str true)))

;; ---------------------------------------------------------------------
;; Public Parser API
;; ---------------------------------------------------------------------

(defn parse-receipt
  "Parse fuel receipt text, attempting LLM APIs if keys are set,
   falling back to rule-based regex extraction otherwise."
  [text]
  (try
    (cond
      (not (str/blank? gemini-api-key))
      (do
        (log/info "Parsing receipt via Gemini API...")
        (parse-via-gemini gemini-api-key text))

      (not (str/blank? openai-api-key))
      (do
        (log/info "Parsing receipt via OpenAI API...")
        (parse-via-openai openai-api-key text))

      :else
      (do
        (log/info "No API keys found. Parsing receipt via regex rules engine (deterministic fallback)...")
        (parse-via-rules text)))
    (catch Exception e
      (log/error e "API parsing failed, falling back to rules engine.")
      (parse-via-rules text))))
