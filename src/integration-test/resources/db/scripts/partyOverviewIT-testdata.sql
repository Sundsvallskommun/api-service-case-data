INSERT INTO errand
(id, created, updated, version, case_title_addition, case_type, created_by, created_by_client, description,
 errand_number, municipality_id, phase, priority, process_id, status, updated_by, updated_by_client, channel,
 namespace, confidential)
VALUES (1, '2026-11-18 08:00:00.000', '2026-11-20 10:15:00.000', 3, 'Storgatan', 'LEASE_REQUEST', 'UNKNOWN',
        'WSO2_test', 'A description that is never published', 'MEX-2026-000001', '2281', 'Aktualisering',
        'MEDIUM', NULL, 'Ärende inkommit', 'UNKNOWN', 'WSO2_test', 'EMAIL', 'SBK_MEX', 0),
       (2, '2026-11-18 08:00:00.000', '2026-11-20 10:15:00.000', 5, 'Nytt parkeringstillstånd',
        'PARKING_PERMIT', 'UNKNOWN', 'WSO2_test', '', 'PRH-2026-000001', '2281', 'Aktualisering', 'MEDIUM',
        NULL, NULL, 'UNKNOWN', 'WSO2_test', 'EMAIL', 'MY_NAMESPACE', 0);

INSERT INTO stakeholder
(id, created, updated, version, ad_account, authorized_signatory, first_name, last_name, organization_name,
 organization_number, person_id, `type`, errand_id, municipality_id, namespace)
VALUES (1, '2026-11-18 08:00:00.000', '2026-11-18 08:00:00.000', 0, NULL, 'Signatory Name', 'Anna', 'Andersson',
        NULL, NULL, '8e2c9f0b-5a3d-4c11-9d0e-2f1b7a6c4d21', 'PERSON', 1, '2281', 'SBK_MEX'),
       (2, '2026-11-18 08:00:00.000', '2026-11-18 08:00:00.000', 0, 'joe01doe', NULL, 'Joe', 'Doe', NULL, NULL,
        '3f0f6c0d-6b6f-4c5e-9c7a-1b2d3e4f5a6b', 'PERSON', 1, '2281', 'SBK_MEX'),
       (3, '2026-11-18 08:00:00.000', '2026-11-18 08:00:00.000', 0, NULL, NULL, 'Kalle', 'Anka', NULL, NULL,
        'd7af5f83-166a-468b-ab86-da8ca30ea97c', 'PERSON', 2, '2281', 'MY_NAMESPACE');

INSERT INTO stakeholder_roles(stakeholder_id, roles, role_order)
VALUES (1, 'APPLICANT', 0),
       (2, 'ADMINISTRATOR', 0),
       (3, 'APPLICANT', 0);

INSERT INTO stakeholder_addresses(stakeholder_id, address_order, address_category, street, house_number, postal_code,
                                  city, country)
VALUES (1, 0, 'POSTAL_ADDRESS', 'Storgatan', '1', '85230', 'Sundsvall', 'Sverige');

INSERT INTO stakeholder_contact_information(stakeholder_id, contact_information_order, contact_type, value)
VALUES (1, 0, 'EMAIL', 'anna@example.com'),
       (1, 1, 'CELLPHONE', '070-1234567');

INSERT INTO stakeholder_extra_parameters(stakeholder_id, extra_parameter_key, extra_parameter_value)
VALUES (1, 'secretKey', 'secretValue');

INSERT INTO case_type(id, type, display_name, municipality_id, namespace, start_process)
VALUES ('00000000-0000-0000-0000-000000000001', 'LEASE_REQUEST', 'Markupplåtelse', '2281', 'SBK_MEX', 1),
       ('00000000-0000-0000-0000-000000000002', 'PARKING_PERMIT', 'Parkeringstillstånd', '2281', 'MY_NAMESPACE', 0);
