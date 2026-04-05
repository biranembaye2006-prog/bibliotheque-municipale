import java.sql.*;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

public class BibliothequeApp {

    static final String DB_URL = "jdbc:sqlite:bibliotheque.db";

    static Connection connect() throws SQLException {
        return DriverManager.getConnection(DB_URL);
    }

    static void initDB() throws SQLException {
        try {
            Class.forName("org.sqlite.JDBC");
        } catch (ClassNotFoundException e) {
            throw new SQLException("Driver SQLite introuvable");
        }
        try (Connection conn = connect(); Statement stmt = conn.createStatement()) {
            stmt.execute("CREATE TABLE IF NOT EXISTS livres (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT," +
                "titre TEXT NOT NULL," +
                "auteur TEXT NOT NULL," +
                "isbn TEXT UNIQUE NOT NULL," +
                "nbExemplaires INTEGER NOT NULL)");

            stmt.execute("CREATE TABLE IF NOT EXISTS membres (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT," +
                "nom TEXT NOT NULL," +
                "prenom TEXT NOT NULL," +
                "email TEXT UNIQUE NOT NULL," +
                "amendeTotal REAL DEFAULT 0)");

            stmt.execute("CREATE TABLE IF NOT EXISTS emprunts (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT," +
                "membreId INTEGER NOT NULL," +
                "livreId INTEGER NOT NULL," +
                "dateEmprunt TEXT NOT NULL," +
                "dateRetourPrevue TEXT NOT NULL," +
                "dateRetourEffective TEXT," +
                "FOREIGN KEY(membreId) REFERENCES membres(id)," +
                "FOREIGN KEY(livreId) REFERENCES livres(id))");

            stmt.execute("CREATE TABLE IF NOT EXISTS caisse (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT," +
                "membreId INTEGER NOT NULL," +
                "montant REAL NOT NULL," +
                "motif TEXT NOT NULL," +
                "date TEXT NOT NULL," +
                "FOREIGN KEY(membreId) REFERENCES membres(id))");

            stmt.execute("CREATE TABLE IF NOT EXISTS vehicule (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT," +
                "immatriculation TEXT NOT NULL," +
                "disponible INTEGER DEFAULT 1)");

            stmt.execute("CREATE TABLE IF NOT EXISTS livraisons (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT," +
                "vehiculeId INTEGER NOT NULL," +
                "destination TEXT NOT NULL," +
                "date TEXT NOT NULL," +
                "FOREIGN KEY(vehiculeId) REFERENCES vehicule(id))");

            stmt.execute("CREATE TABLE IF NOT EXISTS conditions_conservation (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT," +
                "livreId INTEGER NOT NULL," +
                "temperature REAL," +
                "humidite REAL," +
                "etat TEXT NOT NULL," +
                "FOREIGN KEY(livreId) REFERENCES livres(id))");
        }
    }

    static class Livre {
        int id;
        String titre;
        String auteur;
        String isbn;
        int nbExemplaires;

        Livre(String titre, String auteur, String isbn, int nbExemplaires) {
            if (titre == null || titre.isBlank()) throw new IllegalArgumentException("Titre invalide");
            if (auteur == null || auteur.isBlank()) throw new IllegalArgumentException("Auteur invalide");
            if (isbn == null || isbn.isBlank()) throw new IllegalArgumentException("ISBN invalide");
            if (nbExemplaires < 0) throw new IllegalArgumentException("Nombre d'exemplaires invalide");
            this.titre = titre;
            this.auteur = auteur;
            this.isbn = isbn;
            this.nbExemplaires = nbExemplaires;
        }

        void sauvegarder() throws SQLException {
            try (Connection conn = connect();
                 PreparedStatement ps = conn.prepareStatement(
                     "INSERT INTO livres(titre, auteur, isbn, nbExemplaires) VALUES(?,?,?,?)",
                     Statement.RETURN_GENERATED_KEYS)) {
                ps.setString(1, titre);
                ps.setString(2, auteur);
                ps.setString(3, isbn);
                ps.setInt(4, nbExemplaires);
                ps.executeUpdate();
                ResultSet rs = ps.getGeneratedKeys();
                if (rs.next()) id = rs.getInt(1);
            }
        }

        void mettreAJourExemplaires() throws SQLException {
            try (Connection conn = connect();
                 PreparedStatement ps = conn.prepareStatement(
                     "UPDATE livres SET nbExemplaires=? WHERE id=?")) {
                ps.setInt(1, nbExemplaires);
                ps.setInt(2, id);
                ps.executeUpdate();
            }
        }

        @Override
        public String toString() {
            return "[Livre] " + titre + " de " + auteur + " (ISBN: " + isbn + ", Exemplaires: " + nbExemplaires + ")";
        }
    }

    static class Membre {
        int id;
        String nom;
        String prenom;
        String email;
        double amendeTotal;

        Membre(String nom, String prenom, String email) {
            if (nom == null || nom.isBlank()) throw new IllegalArgumentException("Nom invalide");
            if (prenom == null || prenom.isBlank()) throw new IllegalArgumentException("Prénom invalide");
            if (email == null || !email.contains("@")) throw new IllegalArgumentException("Email invalide");
            this.nom = nom;
            this.prenom = prenom;
            this.email = email;
            this.amendeTotal = 0;
        }

        void sauvegarder() throws SQLException {
            try (Connection conn = connect();
                 PreparedStatement ps = conn.prepareStatement(
                     "INSERT INTO membres(nom, prenom, email, amendeTotal) VALUES(?,?,?,?)",
                     Statement.RETURN_GENERATED_KEYS)) {
                ps.setString(1, nom);
                ps.setString(2, prenom);
                ps.setString(3, email);
                ps.setDouble(4, amendeTotal);
                ps.executeUpdate();
                ResultSet rs = ps.getGeneratedKeys();
                if (rs.next()) id = rs.getInt(1);
            }
        }

        void ajouterAmende(double montant, String motif) throws SQLException {
            if (montant <= 0) throw new IllegalArgumentException("Montant d'amende invalide");
            amendeTotal += montant;
            try (Connection conn = connect();
                 PreparedStatement ps = conn.prepareStatement(
                     "UPDATE membres SET amendeTotal=? WHERE id=?")) {
                ps.setDouble(1, amendeTotal);
                ps.setInt(2, id);
                ps.executeUpdate();
            }
            Caisse.enregistrer(this.id, montant, motif);
        }

        @Override
        public String toString() {
            return "[Membre] " + prenom + " " + nom + " (" + email + ") - Amende: " + amendeTotal + "€";
        }
    }

    static class Emprunt {
        int id;
        Membre membre;
        Livre livre;
        LocalDate dateEmprunt;
        LocalDate dateRetourPrevue;
        LocalDate dateRetourEffective;

        Emprunt(Membre membre, Livre livre) {
            if (membre == null) throw new IllegalArgumentException("Membre invalide");
            if (livre == null) throw new IllegalArgumentException("Livre invalide");
            if (livre.nbExemplaires <= 0) throw new IllegalStateException("Aucun exemplaire disponible");
            this.membre = membre;
            this.livre = livre;
            this.dateEmprunt = LocalDate.now();
            this.dateRetourPrevue = dateEmprunt.plusDays(14);
        }

        void sauvegarder() throws SQLException {
            livre.nbExemplaires--;
            livre.mettreAJourExemplaires();
            try (Connection conn = connect();
                 PreparedStatement ps = conn.prepareStatement(
                     "INSERT INTO emprunts(membreId, livreId, dateEmprunt, dateRetourPrevue) VALUES(?,?,?,?)",
                     Statement.RETURN_GENERATED_KEYS)) {
                ps.setInt(1, membre.id);
                ps.setInt(2, livre.id);
                ps.setString(3, dateEmprunt.toString());
                ps.setString(4, dateRetourPrevue.toString());
                ps.executeUpdate();
                ResultSet rs = ps.getGeneratedKeys();
                if (rs.next()) id = rs.getInt(1);
            }
        }

        void retourner() throws SQLException {
            this.dateRetourEffective = LocalDate.now();
            livre.nbExemplaires++;
            livre.mettreAJourExemplaires();
            try (Connection conn = connect();
                 PreparedStatement ps = conn.prepareStatement(
                     "UPDATE emprunts SET dateRetourEffective=? WHERE id=?")) {
                ps.setString(1, dateRetourEffective.toString());
                ps.setInt(2, id);
                ps.executeUpdate();
            }
            if (dateRetourEffective.isAfter(dateRetourPrevue)) {
                long joursRetard = dateRetourPrevue.until(dateRetourEffective).getDays();
                double amende = joursRetard * 0.5;
                membre.ajouterAmende(amende, "Retard de " + joursRetard + " jour(s) pour: " + livre.titre);
            }
        }

        @Override
        public String toString() {
            return "[Emprunt] " + membre.prenom + " " + membre.nom +
                " -> " + livre.titre +
                " | Emprunté: " + dateEmprunt +
                " | Retour prévu: " + dateRetourPrevue +
                (dateRetourEffective != null ? " | Retourné: " + dateRetourEffective : "");
        }
    }

    static class Caisse {
        static void enregistrer(int membreId, double montant, String motif) throws SQLException {
            if (montant <= 0) throw new IllegalArgumentException("Montant invalide");
            try (Connection conn = connect();
                 PreparedStatement ps = conn.prepareStatement(
                     "INSERT INTO caisse(membreId, montant, motif, date) VALUES(?,?,?,?)")) {
                ps.setInt(1, membreId);
                ps.setDouble(2, montant);
                ps.setString(3, motif);
                ps.setString(4, LocalDate.now().toString());
                ps.executeUpdate();
            }
        }

        static void afficherTransactions() throws SQLException {
            System.out.println("\n--- Transactions Caisse ---");
            try (Connection conn = connect();
                 Statement stmt = conn.createStatement();
                 ResultSet rs = stmt.executeQuery(
                     "SELECT c.date, m.prenom || ' ' || m.nom AS membre, c.montant, c.motif " +
                     "FROM caisse c JOIN membres m ON c.membreId = m.id")) {
                while (rs.next()) {
                    System.out.println("[" + rs.getString("date") + "] " +
                        rs.getString("membre") + " - " +
                        rs.getDouble("montant") + "€ (" + rs.getString("motif") + ")");
                }
            }
        }
    }

    static class Vehicule {
        int id;
        String immatriculation;
        boolean disponible;

        Vehicule(String immatriculation) {
            if (immatriculation == null || immatriculation.isBlank())
                throw new IllegalArgumentException("Immatriculation invalide");
            this.immatriculation = immatriculation;
            this.disponible = true;
        }

        void sauvegarder() throws SQLException {
            try (Connection conn = connect();
                 PreparedStatement ps = conn.prepareStatement(
                     "INSERT INTO vehicule(immatriculation, disponible) VALUES(?,?)",
                     Statement.RETURN_GENERATED_KEYS)) {
                ps.setString(1, immatriculation);
                ps.setInt(2, disponible ? 1 : 0);
                ps.executeUpdate();
                ResultSet rs = ps.getGeneratedKeys();
                if (rs.next()) id = rs.getInt(1);
            }
        }

        void effectuerLivraison(String destination) throws SQLException {
            if (!disponible) throw new IllegalStateException("Véhicule non disponible");
            if (destination == null || destination.isBlank())
                throw new IllegalArgumentException("Destination invalide");
            this.disponible = false;
            try (Connection conn = connect()) {
                PreparedStatement ps1 = conn.prepareStatement(
                    "UPDATE vehicule SET disponible=0 WHERE id=?");
                ps1.setInt(1, id);
                ps1.executeUpdate();

                PreparedStatement ps2 = conn.prepareStatement(
                    "INSERT INTO livraisons(vehiculeId, destination, date) VALUES(?,?,?)");
                ps2.setInt(1, id);
                ps2.setString(2, destination);
                ps2.setString(3, LocalDate.now().toString());
                ps2.executeUpdate();
            }
            System.out.println("[Véhicule] Livraison effectuée vers: " + destination);
        }

        void revenirDisponible() throws SQLException {
            this.disponible = true;
            try (Connection conn = connect();
                 PreparedStatement ps = conn.prepareStatement(
                     "UPDATE vehicule SET disponible=1 WHERE id=?")) {
                ps.setInt(1, id);
                ps.executeUpdate();
            }
        }

        @Override
        public String toString() {
            return "[Véhicule] " + immatriculation + " - " + (disponible ? "Disponible" : "En livraison");
        }
    }

    static class ConditionConservation {
        int id;
        Livre livre;
        double temperature;
        double humidite;
        String etat;

        ConditionConservation(Livre livre, double temperature, double humidite) {
            if (livre == null) throw new IllegalArgumentException("Livre invalide");
            if (temperature < -20 || temperature > 50)
                throw new IllegalArgumentException("Température hors plage acceptable");
            if (humidite < 0 || humidite > 100)
                throw new IllegalArgumentException("Humidité hors plage acceptable");
            this.livre = livre;
            this.temperature = temperature;
            this.humidite = humidite;
            this.etat = evaluerEtat(temperature, humidite);
        }

        private String evaluerEtat(double temp, double hum) {
            if (temp >= 15 && temp <= 22 && hum >= 40 && hum <= 60) return "Optimal";
            if (temp < 10 || temp > 30 || hum < 30 || hum > 70) return "Critique";
            return "Acceptable";
        }

        void sauvegarder() throws SQLException {
            try (Connection conn = connect();
                 PreparedStatement ps = conn.prepareStatement(
                     "INSERT INTO conditions_conservation(livreId, temperature, humidite, etat) VALUES(?,?,?,?)",
                     Statement.RETURN_GENERATED_KEYS)) {
                ps.setInt(1, livre.id);
                ps.setDouble(2, temperature);
                ps.setDouble(3, humidite);
                ps.setString(4, etat);
                ps.executeUpdate();
                ResultSet rs = ps.getGeneratedKeys();
                if (rs.next()) id = rs.getInt(1);
            }
        }

        @Override
        public String toString() {
            return "[Conservation] " + livre.titre +
                " | Temp: " + temperature + "°C" +
                " | Humidité: " + humidite + "%" +
                " | État: " + etat;
        }
    }

    public static void main(String[] args) {
        try {
            initDB();
            System.out.println("=== Système de Gestion de Bibliothèque Municipale ===\n");

            Livre l1 = new Livre("Le Petit Prince", "Antoine de Saint-Exupéry", "978-2-07-040850-4", 3);
            l1.sauvegarder();
            System.out.println("Livre ajouté: " + l1);

            Livre l2 = new Livre("1984", "George Orwell", "978-0-452-28423-4", 2);
            l2.sauvegarder();
            System.out.println("Livre ajouté: " + l2);

            Membre m1 = new Membre("Dupont", "Alice", "alice.dupont@email.com");
            m1.sauvegarder();
            System.out.println("Membre inscrit: " + m1);

            Membre m2 = new Membre("Martin", "Bob", "bob.martin@email.com");
            m2.sauvegarder();
            System.out.println("Membre inscrit: " + m2);

            System.out.println("\n--- Emprunt ---");
            Emprunt e1 = new Emprunt(m1, l1);
            e1.sauvegarder();
            System.out.println(e1);

            Emprunt e2 = new Emprunt(m2, l2);
            e2.sauvegarder();
            System.out.println(e2);

            System.out.println("\n--- Retour avec retard simulé ---");
            e1.dateRetourPrevue = LocalDate.now().minusDays(3);
            e1.retourner();
            System.out.println(e1);
            System.out.println("Amende d'Alice après retard: " + m1.amendeTotal + "€");

            System.out.println("\n--- Retour normal ---");
            e2.retourner();
            System.out.println(e2);

            System.out.println("\n--- Véhicule ---");
            Vehicule v1 = new Vehicule("AB-123-CD");
            v1.sauvegarder();
            System.out.println(v1);
            v1.effectuerLivraison("Annexe Nord");
            System.out.println(v1);
            v1.revenirDisponible();
            System.out.println("Retour du véhicule: " + v1);

            System.out.println("\n--- Conditions de Conservation ---");
            ConditionConservation cc1 = new ConditionConservation(l1, 18.5, 50.0);
            cc1.sauvegarder();
            System.out.println(cc1);

            ConditionConservation cc2 = new ConditionConservation(l2, 35.0, 80.0);
            cc2.sauvegarder();
            System.out.println(cc2);

            Caisse.afficherTransactions();

            System.out.println("\n--- État Final du Catalogue ---");
            System.out.println(l1);
            System.out.println(l2);

            System.out.println("\n--- État Final des Membres ---");
            System.out.println(m1);
            System.out.println(m2);

        } catch (SQLException e) {
            System.err.println("Erreur base de données: " + e.getMessage());
        } catch (IllegalArgumentException | IllegalStateException e) {
            System.err.println("Erreur métier: " + e.getMessage());
        }
    }
}
