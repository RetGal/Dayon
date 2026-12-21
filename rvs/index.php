<?php
define('VERSION', "v.1.7");
// name of the database file (may also be a path)
define('DB_NAME', "dayon.db");
// chars to be used to generate the tokens (no lower case!)
define('TOKEN_CHARS', "ABCDEFGHJKLMNPQRSTUVWXYZ123456789:+-!?");
// minimal length of the tokens to be generated (38^N-1 variants)
define('TOKEN_MIN_LENGTH', 4);
// number of seconds after which the token will be purged
define('TOKEN_LIFETIME', 604800);
// maximum number of tokens that can be generated for a single IP
define('TOKEN_LIMIT', 700);
// 8<---8<---8<---
header('Content-type: text/plain');
if (isset($_GET['port'])) {
    $port = clean($_GET['port'], 6);
    if (isValidPort($port)) {
        $address = isset($_GET['addr']) ? clean($_GET['addr'], 45) : $_SERVER['REMOTE_ADDR'];
        $localAddress = isset($_GET['laddr']) ? clean($_GET['laddr'], 45) : 0;
        // param missing = legacy mode (assistant never closed)
        $closed = isset($_GET['closed']) ? clean($_GET['closed'], 2) : 0;
        $ice = isset($_GET['ice']) ? clean($_GET['ice']) : '';
        $pdo = new PDO('sqlite:'.DB_NAME);
        createDatabase($pdo);
        echo createToken($pdo, $address, $port, $localAddress, $closed, $ice),"\n";
        if (rand(0, 5) == 5) {
            removeOldTokens($pdo);
        }
    }
} elseif (isset($_GET['token'])) {
    $token = clean($_GET['token'], TOKEN_MIN_LENGTH * 2);
    $pdo = new PDO('sqlite:'.DB_NAME);
    if (!isset($_GET['v'])) {
        // param missing = legacy mode (assisted never open)
        echo readBasicToken($pdo, $token),"\n";
        updateAssisted($pdo, $token, 0, $_SERVER['REMOTE_ADDR'], 0, 0, '');
    } else {
        $localAddress = isset($_GET['laddr']) ? clean($_GET['laddr'], 45) : 0;
        $ice = isset($_GET['ice']) ? clean($_GET['ice']) : '';
        if (isset($_GET['closed'])) {
            updateAssistant($pdo, $token, clean($_GET['closed'], 2), $localAddress, $ice);
            $side = 'assistant';
        } else {
            $open = isset($_GET['open']) ? clean($_GET['open'], 2) : 0;
            $rport = isset($_GET['rport']) ? clean($_GET['rport'], 6) : 0;
            updateAssisted($pdo, $token, $open, $_SERVER['REMOTE_ADDR'], $rport, $localAddress, $ice);
            $side = 'assisted';
        }
        echo readToken($pdo, $token, clean($_GET['v'], 3), $side),"\n";
    }
} else {
    echo VERSION,"\n";
}

function clean($val, $maxLen = 0) {
    $val = trim(str_replace('*', '', strip_tags($val)));
    return $maxLen ? substr($val, 0, $maxLen) : $val;
}

function isValidPort($port) {
    return is_numeric($port) && $port > 0 && $port < 65536;
}

function createToken($pdo, $address, $port, $localAddress, $closed, $assistantIce) {
    if (checkAvailable($pdo, $address) <= 0) {
        return substr(str_shuffle(TOKEN_CHARS), 0, rand(4, 12))."\n";
    }
    $token = computeToken(TOKEN_MIN_LENGTH);
    $attempt = 0;
    while (!insertToken($pdo, $token, $address, $port, $localAddress, $closed, $assistantIce) && $attempt < 10) {
        $token = computeToken($attempt < TOKEN_MIN_LENGTH ? TOKEN_MIN_LENGTH : round(TOKEN_MIN_LENGTH+$attempt/2));
        $attempt++;
    }
    return $token;
}

function checkAvailable($pdo, $address) {
    $stmt = $pdo->prepare("SELECT COUNT(*) FROM tokens WHERE assistant = :address");
    $stmt->execute([":address" => $address]);
    return TOKEN_LIMIT - $stmt->fetchColumn();
}

function computeToken($length) {
    $token = substr(str_shuffle(TOKEN_CHARS), 0, $length-1);
    return $token.strtoupper(substr(sha1($token), -1));
}

function insertToken($pdo, $token, $address, $port, $localAddress, $closed, $assistantIce) {
    $sql = "INSERT INTO tokens (token,assistant,port,assistant_local,ts,closed,assistant_ice) VALUES (:token,:address,:port,:laddr,:ts,:closed,:assistant_ice)";
    $ts = time();
    // assistant 0 not closed, 1 closed -> ts
    $closed = $closed == 1 ? $ts : 0;
    $stmt = $pdo->prepare($sql);
    $stmt->bindParam(':token', $token, PDO::PARAM_STR, 7);
    $stmt->bindParam(':address', $address, PDO::PARAM_STR);
    $stmt->bindParam(':port', $port, PDO::PARAM_INT);
    $stmt->bindParam(':laddr', $localAddress, PDO::PARAM_STR);
    $stmt->bindParam(':ts', $ts, PDO::PARAM_INT);
    $stmt->bindParam(':closed', $closed, PDO::PARAM_INT);
    $stmt->bindParam(':assistant_ice', $assistantIce, PDO::PARAM_STR);
    $success = $stmt->execute();
    if (!$success) {
        // print_r($stmt->errorInfo());
        return 0;
    } else {
        return 1;
    }
}

function removeOldTokens($pdo) {
    $stmt = $pdo->prepare("DELETE FROM tokens WHERE ts < ?");
    $stmt->execute([time() - TOKEN_LIFETIME]);
}

function readBasicToken($pdo, $token) {
    $stmt = $pdo->prepare("SELECT assistant,port FROM tokens WHERE token = :token");
    if ($stmt->execute([":token" => $token]) && ($row = $stmt->fetch(PDO::FETCH_NUM))) {
        return "$row[0]*$row[1]";
    }
    return "";
}

function readToken($pdo, $token, $version, $side) {
    $sql = "SELECT assistant,port,assistant_local,closed,assisted,rport,assisted_local,open,assistant_ice,assisted_ice FROM tokens WHERE token = :token";
    $stmt = $pdo->prepare($sql);
    if (!$stmt->execute([":token" => $token]) || !($row = $stmt->fetch(PDO::FETCH_ASSOC))) {
        return "";
    }
    $assistant = $row['assistant'];
    $port = $row['port'];
    $assistantLocal = $row['assistant_local'];
    $closed = $row['closed'];
    $assisted = $row['assisted'];
    $rport = $row['rport'];
    $assistedLocal = $row['assisted_local'];
    $open = $row['open'];
    $assistantIce = $row['assistant_ice'];
    $assistedIce = $row['assisted_ice'];
    switch ($version) {
        case "1.3":
            return "$assistant*$port*$closed*$assisted*$rport*$open";
        case "1.4":
            return "$assistant*$port*$assistantLocal*$closed*$assisted*$rport*$assistedLocal*$open";
    }
    if ($side == "assistant") {
        return "$assisted*$rport*$assistedLocal*$open*$port*$assistedIce";
    }
    return "$assistant*$port*$assistantLocal*$closed*$rport*$assistantIce";
}

function updateAssisted($pdo, $token, $open, $address, $rport, $localAddress, $ice) {
    // assisted -1 unknown, 0 not open, 1 open -> ts
    // prevent updates of open from a known to an unknown state
    $ts = time();
    $open = $open == 1 ? $ts : $open;
    $sql = "UPDATE tokens SET assisted = :address, rport = :rport, assisted_local = :laddr,"
         . " open = CASE WHEN ((:open != -1) OR (:open = -1 AND (open = -1 OR open IS NULL)))"
         . " THEN :open ELSE open END, ts = :ts";
    if (!empty($ice)) {
        $sql .= ", assisted_ice = :assisted_ice";
    }
    $stmt = $pdo->prepare($sql." WHERE token = :token");
    $stmt->bindParam(':address', $address, PDO::PARAM_STR);
    $stmt->bindParam(':open', $open, PDO::PARAM_INT);
    $stmt->bindParam(':rport', $rport, PDO::PARAM_INT);
    $stmt->bindParam(':ts', $ts, PDO::PARAM_INT);
    $stmt->bindParam(':token', $token, PDO::PARAM_STR, 7);
    $stmt->bindParam(':laddr', $localAddress, PDO::PARAM_STR);
    if (!empty($ice)) {
        $stmt->bindParam(':assisted_ice', $ice, PDO::PARAM_STR);
    }
    $stmt->execute();
}

function updateAssistant($pdo, $token, $closed, $localAddress, $ice) {
    $ts = time();
    $closed = $closed == 0 ? 0 : $ts;
    $sql = "UPDATE tokens SET assistant_local = :laddr, closed = :closed, ts = :ts";
    if (!empty($ice)) {
        $sql .= ", assistant_ice = :assistant_ice";
    }
    $stmt = $pdo->prepare($sql." WHERE token = :token");
    $stmt->bindParam(':closed', $closed, PDO::PARAM_INT);
    $stmt->bindParam(':ts', $ts, PDO::PARAM_INT);
    $stmt->bindParam(':token', $token, PDO::PARAM_STR, 7);
    $stmt->bindParam(':laddr', $localAddress, PDO::PARAM_STR);
    if (!empty($ice)) {
        $stmt->bindParam(':assistant_ice', $ice, PDO::PARAM_STR);
    }
    $stmt->execute();
}

function createDatabase($pdo) {
    $pdo->exec("CREATE TABLE IF NOT EXISTS `tokens` (`token` TEXT,`assistant` TEXT,`port` INTEGER,`assistant_local` TEXT,`closed` INTEGER,`assisted` TEXT,`rport` INTEGER,`assisted_local` TEXT,`open` INTEGER,`ts` INTEGER,`assistant_ice` TEXT, `assisted_ice` TEXT, CONSTRAINT `tokens` PRIMARY KEY(`token`));");
    // print_r($stmt->errorInfo());
}
?>