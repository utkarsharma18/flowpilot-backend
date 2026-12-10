CREATE FUNCTION prevent_published_version_changes() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    IF OLD.status = 'PUBLISHED' THEN
        RAISE EXCEPTION 'Published workflow versions are immutable' USING ERRCODE = '23514';
    END IF;
    IF TG_OP = 'DELETE' THEN
        RETURN OLD;
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER workflow_versions_protect_publication
BEFORE UPDATE OR DELETE ON workflow_template_versions
FOR EACH ROW EXECUTE FUNCTION prevent_published_version_changes();

CREATE FUNCTION require_editable_workflow_version(version_id UUID) RETURNS void
LANGUAGE plpgsql AS $$
DECLARE version_status VARCHAR(20);
BEGIN
    SELECT status INTO version_status FROM workflow_template_versions WHERE id = version_id FOR SHARE;
    IF version_status = 'PUBLISHED' THEN
        RAISE EXCEPTION 'Published workflow graph rows are immutable' USING ERRCODE = '23514';
    END IF;
END;
$$;

CREATE FUNCTION prevent_published_graph_changes() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP <> 'INSERT' THEN
        PERFORM require_editable_workflow_version(OLD.template_version_id);
    END IF;
    IF TG_OP = 'DELETE' THEN
        RETURN OLD;
    END IF;
    IF TG_OP = 'INSERT' OR NEW.template_version_id <> OLD.template_version_id THEN
        PERFORM require_editable_workflow_version(NEW.template_version_id);
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER workflow_nodes_protect_publication
BEFORE INSERT OR UPDATE OR DELETE ON workflow_nodes
FOR EACH ROW EXECUTE FUNCTION prevent_published_graph_changes();

CREATE TRIGGER workflow_edges_protect_publication
BEFORE INSERT OR UPDATE OR DELETE ON workflow_edges
FOR EACH ROW EXECUTE FUNCTION prevent_published_graph_changes();
