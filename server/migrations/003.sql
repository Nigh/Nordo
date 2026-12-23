CREATE INDEX personalTask ON entities(private,json_extract(body,'$.taskId')) WHERE kind='personal';
CREATE TABLE merged(user TEXT,source TEXT,PRIMARY KEY(user,source));
CREATE TABLE hooks(id TEXT PRIMARY KEY,user TEXT REFERENCES users ON DELETE CASCADE,list TEXT,direction TEXT,url TEXT,events TEXT,secret TEXT UNIQUE,enabled INTEGER DEFAULT 1);
CREATE INDEX hooksList ON hooks(list,direction,enabled);
CREATE TABLE deliveries(id TEXT PRIMARY KEY,hook TEXT REFERENCES hooks ON DELETE CASCADE,event TEXT,task TEXT,payload TEXT,created INTEGER DEFAULT(unixepoch()),next INTEGER DEFAULT(unixepoch()),attempts INTEGER DEFAULT 0,status TEXT DEFAULT 'pending',schedule TEXT,UNIQUE(hook,event,task,schedule));
CREATE INDEX dueDelivery ON deliveries(next);
CREATE TABLE hookRequests(hook TEXT REFERENCES hooks ON DELETE CASCADE,key TEXT,hash TEXT,task TEXT,PRIMARY KEY(hook,key));
CREATE TRIGGER revokeHook AFTER DELETE ON members BEGIN
 DELETE FROM hooks WHERE user=old.user AND list=old.list;
END;
PRAGMA user_version=3;
